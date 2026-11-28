package com.lexvay.academic;

import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.sshd.client.keyverifier.ServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.config.keys.KeyUtils;

/**
 * Accepts one host key only: the one whose SHA-256 fingerprint the source was configured with. There is no trust on first
 * use and no known-hosts file. The check runs during key exchange, before any credential is offered, so a server that is
 * not the pinned one never sees the account name or the key.
 */
final class PinnedHostKey implements ServerKeyVerifier {

    private final String pinned;
    private final AtomicReference<String> refused = new AtomicReference<>();

    PinnedHostKey(String pinnedFingerprint) {
        this.pinned = pinnedFingerprint;
    }

    @Override
    public boolean verifyServerKey(ClientSession session, SocketAddress remoteAddress, PublicKey serverKey) {
        String offered = KeyUtils.getFingerPrint(serverKey);
        boolean match = MessageDigest.isEqual(pinned.getBytes(StandardCharsets.UTF_8), offered.getBytes(StandardCharsets.UTF_8));
        if (!match) {
            refused.set(offered);
        }
        return match;
    }

    /** The fingerprint of the key the server offered when it was not the pinned one; null while none was refused. */
    String refusedFingerprint() {
        return refused.get();
    }
}
