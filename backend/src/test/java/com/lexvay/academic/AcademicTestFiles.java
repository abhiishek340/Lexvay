package com.lexvay.academic;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * The drop root and the SFTP key file every database test starts with. They are properties of the one shared application
 * context, not of the academic tests alone: a context of its own would hold another pool of connections for the whole run,
 * and the database of the tests has a fixed number of them.
 */
public final class AcademicTestFiles {

    public static final String KEY_VARIABLE = "LEXVAY_ACADEMIC_KEY_TEST";
    public static final Path DROP_ROOT = createDirectory("lexvay-drop-");
    public static final KeyPair CLIENT_KEY = LoopbackSftpServer.newClientKeyPair();
    private static final Path KEY_FILE = DROP_ROOT.resolveSibling(DROP_ROOT.getFileName() + "-key.pem");

    static {
        String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(CLIENT_KEY.getPrivate().getEncoded());
        try {
            Files.writeString(KEY_FILE, "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private AcademicTestFiles() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("lexvay.academic.drop-root", DROP_ROOT::toString);
        registry.add("lexvay.academic.sftp-timeout", () -> "10s");
        registry.add("lexvay.academic.max-export-bytes", () -> "1MB");
        registry.add(KEY_VARIABLE, KEY_FILE::toString);
    }

    private static Path createDirectory(String prefix) {
        try {
            return Files.createTempDirectory(prefix).toRealPath();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
