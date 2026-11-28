package com.lexvay.academic;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * A new export to read. A DROP_FOLDER names {@code dropPath}, a folder under the server's drop root; an SFTP source names
 * the account, its pinned host key and the environment variable that holds the path of its private key. The fields of the
 * other kind must be left out. {@code programScope} lists the institution's ids of the programs to accept; left out, every
 * program of the export is.
 */
public record CreateAcademicSourceRequest(
        @NotBlank @Size(max = 150) String label,
        @NotNull AcademicSourceKind kind,
        @Size(max = 100) List<@NotBlank @Size(max = 200) String> programScope,
        @NotNull @Min(15) @Max(10080) Integer scheduleMinutes,
        @Size(max = 300) String dropPath,
        @Pattern(regexp = "^[A-Za-z0-9.:-]{1,253}$", message = "must be a host name or an address") String host,
        @Min(1) @Max(65535) Integer port,
        @Pattern(regexp = "^[A-Za-z0-9._-]{1,64}$", message = "must be a user name of letters, digits, dots, dashes and underscores") String user,
        @Pattern(regexp = "^/.{0,499}$", message = "must be an absolute path") String remoteDirectory,
        @Pattern(regexp = "^SHA256:[A-Za-z0-9+/]{43}$", message = "must be a SHA256 fingerprint, as ssh-keygen -l prints it") String hostKeyFingerprint,
        @Pattern(regexp = "^LEXVAY_ACADEMIC_KEY_[A-Z0-9_]{1,60}$", message = "must be an environment variable named LEXVAY_ACADEMIC_KEY_...") String privateKeyEnv) {
}
