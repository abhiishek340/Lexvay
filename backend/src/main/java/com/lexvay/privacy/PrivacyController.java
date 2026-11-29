package com.lexvay.privacy;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** An administrator's side of the privacy screen: what it holds, and what the tenant tells it about itself. */
@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasRole('ADMIN')")
public class PrivacyController {

    public record SettingsRequest(@NotNull @Size(max = PrivacySettings.MAX_ENTRIES) List<@NotNull @Size(max = 32) String> studentIdMasks,
                                  @NotNull @Size(max = PrivacySettings.MAX_ENTRIES) List<@NotNull @Size(max = 253) String> staffEmailDomains) {
    }

    private final PrivacyService service;

    public PrivacyController(PrivacyService service) {
        this.service = service;
    }

    @GetMapping("/privacy/settings")
    PrivacySettings settings() {
        return service.settings();
    }

    @PutMapping("/privacy/settings")
    PrivacySettings changeSettings(@Valid @RequestBody SettingsRequest request) {
        return service.changeSettings(request.studentIdMasks(), request.staffEmailDomains());
    }

    @PostMapping("/documents/{id}/privacy/confirm-clean")
    PrivacyState confirmClean(@PathVariable UUID id) {
        return service.confirmClean(id);
    }

    @PostMapping("/documents/{id}/privacy/withdraw")
    PrivacyState withdraw(@PathVariable UUID id) {
        return service.withdraw(id);
    }
}
