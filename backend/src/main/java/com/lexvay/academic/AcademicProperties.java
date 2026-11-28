package com.lexvay.academic;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Where drop folders live and how long the server waits on an SFTP account. {@code dropRoot} is empty when no drop folder
 * is configured; a DROP_FOLDER source can then not be added. The scheduler's own switch is {@code lexvay.academic.enabled}.
 */
@Validated
@ConfigurationProperties("lexvay.academic")
public record AcademicProperties(
        @DefaultValue("") @NotNull String dropRoot,
        @DefaultValue("30s") @NotNull Duration sftpTimeout) {

    public boolean hasDropRoot() {
        return !dropRoot.isBlank();
    }
}
