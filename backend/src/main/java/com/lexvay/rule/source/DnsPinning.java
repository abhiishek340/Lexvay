package com.lexvay.rule.source;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Whether DNS pinning ({@link PinnedHosts}) is in force in this JVM (SEC-14, D-816). The JVM loads {@link PinnedResolverProvider}
 * only when the application's classes are on the system class path, which they are under the extracted jar, Maven and the
 * tests, and are not when a Spring Boot executable jar is run directly. Without it every fetch would resolve the host a second
 * time, unpinned, and nothing would say so, so this asks the JVM to resolve a name that only the provider answers, once, when
 * the application starts. If the answer is not the provider's, fetching refuses to run ({@link #requireActive()}), the rule
 * source scheduler does not start, and the health report says so.
 */
@Component
public class DnsPinning {

    /** What an operator is told, and what a refused fetch records. */
    public static final String NOT_ACTIVE = "DNS pinning is not active; run from the extracted layers "
            + "(java -Djarmode=tools -jar app.jar extract, then java -jar the extracted app.jar)";

    private final boolean active;

    private static final Logger log = LoggerFactory.getLogger(DnsPinning.class);

    @Autowired
    public DnsPinning() {
        this(answersTheProbe());
        if (active) {
            log.info("DNS pinning is active");
        } else {
            log.error(NOT_ACTIVE);
        }
    }

    /** For a test that needs the check to have failed. */
    DnsPinning(boolean active) {
        this.active = active;
    }

    public boolean active() {
        return active;
    }

    /** @throws FetchRejected when pinning is not in force, so no request leaves unpinned */
    public void requireActive() {
        if (!active) {
            throw new FetchRejected(NOT_ACTIVE);
        }
    }

    private static boolean answersTheProbe() {
        try {
            return InetAddress.getByName(PinnedResolverProvider.PROBE_HOST).equals(PinnedResolverProvider.probeAddress());
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
