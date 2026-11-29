package com.lexvay.academic;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Where drop folders live, how long the server waits on an SFTP account, and how many bytes of documents one export may
 * bring in (SEC-4: each file is bounded by the upload limit and the manifest by its schema, so this bounds the sum).
 * {@code dropRoot} is empty when no drop folder is configured; a DROP_FOLDER source can then not be added. The scheduler's
 * own switch is {@code lexvay.academic.enabled}.
 */
@Validated
@ConfigurationProperties("lexvay.academic")
public record AcademicProperties(
        @DefaultValue("") @NotNull String dropRoot,
        @DefaultValue("30s") @NotNull Duration sftpTimeout,
        @DefaultValue("1GB") @NotNull DataSize maxExportBytes) {

    public boolean hasDropRoot() {
        return !dropRoot.isBlank();
    }
}
