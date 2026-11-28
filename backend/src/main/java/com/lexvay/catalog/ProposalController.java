package com.lexvay.catalog;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ProposalController {

    public record Requested(UUID jobId) {
    }

    private final ProposalService service;

    public ProposalController(ProposalService service) {
        this.service = service;
    }

    /** Long operation: 202 with the job that reads the document. */
    @PostMapping("/programs/{programId}/catalog-documents/{documentId}/propose")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAnyRole('ADMIN', 'REVIEWER')")
    Requested propose(@PathVariable UUID programId, @PathVariable UUID documentId) {
        return new Requested(service.requestReading(programId, documentId));
    }

    /** Open to every signed-in role. */
    @GetMapping("/programs/{programId}/proposals")
    List<Proposal> list(@PathVariable UUID programId) {
        return service.list(programId);
    }

    @PostMapping("/proposals/{id}/decision")
    @PreAuthorize("hasAnyRole('ADMIN', 'REVIEWER')")
    Proposal decide(@PathVariable UUID id, @Valid @RequestBody DecisionRequest request) {
        return service.decide(id, request);
    }
}
