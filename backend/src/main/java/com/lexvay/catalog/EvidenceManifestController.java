package com.lexvay.catalog;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class EvidenceManifestController {

    private final EvidenceManifestService service;

    public EvidenceManifestController(EvidenceManifestService service) {
        this.service = service;
    }

    /** Open to every signed-in role. */
    @GetMapping("/programs/{programId}/evidence-manifest")
    EvidenceManifest read(@PathVariable UUID programId) {
        return service.manifest(programId);
    }
}
