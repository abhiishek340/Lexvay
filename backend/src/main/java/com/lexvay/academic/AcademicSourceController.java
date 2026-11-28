package com.lexvay.academic;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/academic-sources")
@Validated
public class AcademicSourceController {

    private final AcademicSourceService service;

    public AcademicSourceController(AcademicSourceService service) {
        this.service = service;
    }

    /** Every signed-in role sees the sources with their health. Nothing in them is secret. */
    @GetMapping
    List<AcademicSource> list() {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    AcademicSource create(@Valid @RequestBody CreateAcademicSourceRequest request) {
        return service.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    AcademicSource update(@PathVariable UUID id, @Valid @RequestBody UpdateAcademicSourceRequest request) {
        return service.update(id, request);
    }

    /** Long operation: the sync runs as a job. */
    @PostMapping("/{id}/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('ADMIN')")
    AcademicSourceService.SyncQueued sync(@PathVariable UUID id) {
        return service.syncNow(id);
    }

    /** Newest first. */
    @GetMapping("/{id}/syncs")
    List<AcademicSync> syncs(@PathVariable UUID id, @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return service.syncs(id, limit);
    }
}
