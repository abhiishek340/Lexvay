package com.lexvay.academic;

import java.io.IOException;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;

/**
 * An SFTP server inside the test, on a port of the loopback interface the system picks. It serves a directory, accepts the
 * public keys it was told to accept for one user, and counts the logins it was asked to judge, so a test can prove that a
 * wrong host key was refused before any credential was offered. Nothing leaves the machine.
 */
final class LoopbackSftpServer implements AutoCloseable {

    static final String USER = "lexvay-export";

    private final SshServer server;
    private final KeyPair hostKey;
    private final Set<PublicKey> authorized = ConcurrentHashMap.newKeySet();
    private final AtomicInteger authenticationAttempts = new AtomicInteger();

    LoopbackSftpServer(Path root) throws IOException {
        hostKey = newKeyPair();
        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0);
        server.setKeyPairProvider(KeyPairProvider.wrap(hostKey));
        server.setPublickeyAuthenticator((user, key, session) -> {
            authenticationAttempts.incrementAndGet();
            return USER.equals(user) && authorized.stream().anyMatch(known -> KeyUtils.compareKeys(known, key));
        });
        server.setSubsystemFactories(List.of(new SftpSubsystemFactory.Builder().build()));
        server.setFileSystemFactory(new VirtualFileSystemFactory(root));
        server.start();
    }

    static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The key of the account. RSA, because the PKCS#8 file of an EC key carries no public half for the client to load. */
    static KeyPair newClientKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    int port() {
        return server.getPort();
    }

    /** What {@code ssh-keygen -l} would print for the server's host key: the value an administrator pins. */
    String fingerprint() {
        return KeyUtils.getFingerPrint(hostKey.getPublic());
    }

    /** What a different server would show, to try a host key that is not the pinned one. */
    static String anotherFingerprint() {
        return KeyUtils.getFingerPrint(newKeyPair().getPublic());
    }

    void authorize(PublicKey key) {
        authorized.add(key);
    }

    void revokeAll() {
        authorized.clear();
    }

    int authenticationAttempts() {
        return authenticationAttempts.get();
    }

    @Override
    public void close() throws IOException {
        server.stop(true);
    }
}
