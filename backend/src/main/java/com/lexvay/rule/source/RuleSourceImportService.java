package com.lexvay.rule.source;

import com.lexvay.audit.AuditService;
import com.lexvay.common.ConflictException;
import com.lexvay.common.TenantContext;
import com.lexvay.document.DocumentService;
import com.lexvay.rule.source.RuleSourceRepository.Address;
import com.lexvay.tenant.DataMode;
import com.lexvay.tenant.TenantRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Imports a registry file of rule sources (RG-3, D-581). The file states addresses and governance; every source it
 * creates is UNREVIEWED, so the scheduler never fetches it until a person has read its terms and robots.txt and
 * permitted it (RG-2), and the import queues no check and resolves no host. Importing is idempotent on the
 * jurisdiction and address: a source the organisation already monitors is left as it is, so an import can never undo
 * a review. A DEMO organisation does not import real addresses (MODE-1).
 */
@Service
public class RuleSourceImportService {

    /** A registry file is a list of a few addresses; anything larger is not one. */
    static final int MAX_FILE_BYTES = 256 * 1024;

    /**
     * @param imported         how many sources were created
     * @param alreadyMonitored how many were left as they were
     * @param sha256           the hash of the file, which the audit entry names
     */
    public record Imported(int imported, int alreadyMonitored, String sha256) {
    }

    private record Prepared(CreateRuleSourceRequest request, SourceGovernance governance) {

        Address address() {
            return new Address(request.jurisdictionCode(), request.url());
        }
    }

    private final RuleSourceService sourceService;
    private final RuleSourceRepository sources;
    private final TenantRepository tenants;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Validator validator;

    public RuleSourceImportService(RuleSourceService sourceService, RuleSourceRepository sources, TenantRepository tenants,
                                   AuditService audit, ObjectMapper json, Validator validator) {
        this.sourceService = sourceService;
        this.sources = sources;
        this.tenants = tenants;
        this.audit = audit;
        this.json = json;
        this.validator = validator;
    }

    /**
     * @throws IllegalArgumentException (HTTP 400) when the file is not a valid registry
     * @throws ConflictException (HTTP 409) when the organisation holds demo data
     */
    @Transactional
    public Imported importRegistry(byte[] file) {
        SourceRegistryFile registry = parse(file);
        List<Prepared> prepared = prepare(registry);
        if (tenants.currentDataMode() == DataMode.DEMO) {
            throw new ConflictException("A demo organisation does not import real rule sources");
        }
        Set<Address> monitored = new HashSet<>(sources.monitoredAmong(prepared.stream().map(p -> p.request().url()).toList()));
        int imported = 0;
        for (Prepared source : prepared) {
            if (monitored.add(source.address())) {
                sourceService.register(source.request(), source.governance());
                imported++;
            }
        }
        String sha256 = DocumentService.sha256(file);
        audit.record("RULE_SOURCES_IMPORTED", "tenant", TenantContext.require(),
                Map.of("registry", registry.registry(), "count", imported, "alreadyMonitored", prepared.size() - imported, "sha256", sha256));
        return new Imported(imported, prepared.size() - imported, sha256);
    }

    private SourceRegistryFile parse(byte[] file) {
        if (file.length > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("The file is larger than " + MAX_FILE_BYTES / 1024 + " KiB, which no registry file is");
        }
        SourceRegistryFile registry;
        try {
            registry = json.readValue(file, SourceRegistryFile.class);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The file is not a registry of rule sources: " + e.getOriginalMessage(), e);
        }
        if (registry == null || registry.registry() == null || registry.registry().isBlank()) {
            throw new IllegalArgumentException("The file must name its registry");
        }
        if (registry.sources() == null || registry.sources().isEmpty() || registry.sources().size() > 50) {
            throw new IllegalArgumentException("The file must list between 1 and 50 sources");
        }
        return registry;
    }

    /** Each source checked with the rules of the API's own requests, so a file cannot state what an administrator could not. */
    private List<Prepared> prepare(SourceRegistryFile registry) {
        List<Prepared> prepared = new ArrayList<>();
        for (int i = 0; i < registry.sources().size(); i++) {
            SourceRegistryFile.Entry entry = registry.sources().get(i);
            if (entry == null) {
                throw new IllegalArgumentException("sources[" + i + "] is empty");
            }
            CreateRuleSourceRequest request = entry.request();
            GovernanceRequest governance = entry.governance();
            Set<String> problems = new TreeSet<>();
            Stream.of(validator.validate(entry), validator.validate(request), validator.validate(governance))
                    .flatMap(Set::stream).map(RuleSourceImportService::describe).forEach(problems::add);
            if (!problems.isEmpty()) {
                throw new IllegalArgumentException("sources[" + i + "]: " + String.join("; ", problems));
            }
            if (governance.accessStatus() != AccessStatus.UNREVIEWED) {
                throw new IllegalArgumentException("sources[" + i + "]: an imported source must be UNREVIEWED; "
                        + "access is permitted by a person who has read its terms and robots.txt");
            }
            SourceGovernance stated = governance.governance();
            stated.requireToAllow(URI.create(request.url()));
            prepared.add(new Prepared(request, stated));
        }
        return prepared;
    }

    private static String describe(ConstraintViolation<?> violation) {
        return violation.getPropertyPath() + " " + violation.getMessage();
    }
}
