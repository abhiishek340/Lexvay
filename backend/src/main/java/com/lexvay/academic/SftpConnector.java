package com.lexvay.academic;

import com.lexvay.job.JobDeadline;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.auth.pubkey.UserAuthPublicKeyFactory;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.keyprovider.FileKeyPairProvider;
import org.apache.sshd.core.CoreModuleProperties;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Reads an export from a read-only SFTP account with public-key authentication (D-598). Only {@code lstat} and reads are
 * ever sent. The server's host key must be the pinned one ({@link PinnedHostKey}), and the private key is read from the
 * file that an environment variable names, so it is never in the database. Connection, login and idle time are bounded by
 * {@code lexvay.academic.sftp-timeout}, and a read looks at the job's deadline ({@link JobDeadline}) between pieces, so a server
 * that sends a byte every few seconds cannot outlast it. A server that cannot be reached is a failure worth retrying; a host key that is
 * not the pinned one and a login the server refuses are {@link ExportRejected}.
 */
@Component
class SftpConnector implements ExportConnector {

    /** A file is read in pieces of this size, so that the deadline of the job is looked at between them (SEC-14). */
    private static final int CHUNK_BYTES = 32 * 1024;

    private final AcademicProperties properties;
    private final Environment environment;

    SftpConnector(AcademicProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @Override
    public AcademicSourceKind kind() {
        return AcademicSourceKind.SFTP;
    }

    @Override
    public ExportSession open(AcademicSource source) {
        AcademicSource.Connection connection = source.connection();
        Path keyFile = keyFile(connection.privateKeyEnv());
        PinnedHostKey hostKey = new PinnedHostKey(connection.hostKeyFingerprint());
        Duration timeout = properties.sftpTimeout();

        SshClient client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(hostKey);
        client.setKeyIdentityProvider(new FileKeyPairProvider(keyFile));
        client.setUserAuthFactories(List.of(UserAuthPublicKeyFactory.INSTANCE));
        CoreModuleProperties.IO_CONNECT_TIMEOUT.set(client, timeout);
        CoreModuleProperties.AUTH_TIMEOUT.set(client, timeout);
        CoreModuleProperties.IDLE_TIMEOUT.set(client, timeout);
        client.start();
        ClientSession session = null;
        try {
            try {
                session = client.connect(connection.user(), connection.host(), connection.port()).verify(timeout).getClientSession();
            } catch (IOException e) {
                failIfHostKeyRefused(connection, hostKey, e);
                throw new UncheckedIOException("The SFTP server " + connection.host() + " cannot be reached", e);
            }
            try {
                session.auth().verify(timeout);
            } catch (IOException e) {
                failIfHostKeyRefused(connection, hostKey, e);
                throw new ExportRejected("The SFTP server " + connection.host() + " did not accept the login of " + connection.user()
                        + " with the configured key", e);
            }
            try {
                return new Session(client, session, SftpClientFactory.instance().createSftpClient(session), connection.remoteDirectory());
            } catch (IOException e) {
                throw new UncheckedIOException("The SFTP subsystem of " + connection.host() + " cannot be opened", e);
            }
        } catch (RuntimeException e) {
            close(client, session);
            throw e;
        }
    }

    private static void failIfHostKeyRefused(AcademicSource.Connection connection, PinnedHostKey hostKey, IOException cause) {
        if (hostKey.refusedFingerprint() != null) {
            throw new ExportRejected("The host key of " + connection.host() + " (" + hostKey.refusedFingerprint()
                    + ") is not the pinned one; nothing was sent to it", cause);
        }
    }

    private Path keyFile(String variable) {
        String value = environment.getProperty(variable);
        if (value == null || value.isBlank()) {
            throw new ExportRejected("The environment variable " + variable + " does not name a key file");
        }
        Path file = Path.of(value);
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            throw new ExportRejected("The key file named by " + variable + " cannot be read");
        }
        return file;
    }

    private static void close(SshClient client, ClientSession session) {
        if (session != null) {
            session.close(true);
        }
        client.stop();
    }

    private static final class Session implements ExportSession {

        private final SshClient client;
        private final ClientSession session;
        private final SftpClient sftp;
        private final String directory;

        Session(SshClient client, ClientSession session, SftpClient sftp, String directory) {
            this.client = client;
            this.session = session;
            this.sftp = sftp;
            this.directory = directory.endsWith("/") ? directory.substring(0, directory.length() - 1) : directory;
        }

        @Override
        public byte[] read(String relativePath, long maxBytes) {
            JobDeadline.check();
            List<String> segments = ExportPaths.segments(relativePath);
            String path = directory;
            try {
                for (int i = 0; i < segments.size(); i++) {
                    path = path + "/" + segments.get(i);
                    SftpClient.Attributes attributes = lstat(path, relativePath);
                    boolean last = i == segments.size() - 1;
                    if (attributes.isSymbolicLink()) {
                        throw new ExportRejected("The path " + ExportPaths.printable(relativePath)
                                + " goes through a symbolic link, which is not followed");
                    }
                    if (last ? !attributes.isRegularFile() : !attributes.isDirectory()) {
                        throw new ExportRejected("The path " + ExportPaths.printable(relativePath)
                                + (last ? " is not a regular file" : " is not a directory"));
                    }
                    if (last && attributes.getSize() > maxBytes) {
                        throw new ExportRejected("The file " + ExportPaths.printable(relativePath) + " is larger than " + maxBytes + " bytes");
                    }
                }
                try (InputStream in = sftp.read(path)) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] chunk = new byte[CHUNK_BYTES];
                    for (int count = in.read(chunk); count >= 0; count = in.read(chunk)) {
                        JobDeadline.check();
                        if (bytes.size() + (long) count > maxBytes) {
                            throw new ExportRejected("The file " + ExportPaths.printable(relativePath) + " is larger than " + maxBytes + " bytes");
                        }
                        bytes.write(chunk, 0, count);
                    }
                    return bytes.toByteArray();
                }
            } catch (IOException e) {
                throw new UncheckedIOException("The SFTP server failed while reading " + ExportPaths.printable(relativePath), e);
            }
        }

        private SftpClient.Attributes lstat(String path, String relativePath) throws IOException {
            try {
                return sftp.lstat(path);
            } catch (SftpException e) {
                if (e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                    throw new ExportRejected("The path " + ExportPaths.printable(relativePath) + " does not exist");
                }
                throw e;
            }
        }

        @Override
        public void close() {
            try {
                sftp.close();
            } catch (IOException ignored) {
                // The session is closed next either way.
            }
            SftpConnector.close(client, session);
        }
    }
}
