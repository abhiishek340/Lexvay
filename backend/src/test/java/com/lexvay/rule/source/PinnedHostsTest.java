package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The JVM asks {@link PinnedResolverProvider} to resolve every name, and a pinned name resolves to what was checked (SEC-14).
 * Each test names a host of its own, because the JVM caches what a name resolved to.
 */
class PinnedHostsTest {

    private static String host() {
        return "pinned-" + UUID.randomUUID() + ".test";
    }

    private static InetAddress address(String literal) throws UnknownHostException {
        return InetAddress.getByName(literal);
    }

    @Test
    void aPinnedNameResolvesToTheCheckedAddressesThroughTheJvmsResolver() throws UnknownHostException {
        String host = host();
        InetAddress checked = address("203.0.113.10");

        try (PinnedHosts.Pin pin = PinnedHosts.pin(host, new InetAddress[] {checked})) {
            assertThat(InetAddress.getAllByName(host)).containsExactly(checked);
        }
    }

    @Test
    void aNameThatIsNotPinnedResolvesAsItAlwaysDid() {
        assertThat(PinnedHosts.lookup(host())).isEmpty();
        assertThatThrownBy(() -> InetAddress.getAllByName(host())).isInstanceOf(UnknownHostException.class);
        assertThat(providerIsRegistered()).isTrue();
    }

    @Test
    void thePinIsReleasedWhenItIsClosedAndClosingTwiceIsHarmless() throws UnknownHostException {
        String host = host();
        PinnedHosts.Pin pin = PinnedHosts.pin(host, new InetAddress[] {address("203.0.113.10")});
        assertThat(PinnedHosts.lookup(host)).isPresent();

        pin.close();
        pin.close();

        assertThat(PinnedHosts.lookup(host)).isEmpty();
    }

    @Test
    void twoRequestsToOneHostKeepTheirOwnPinsAndTheNameIsCaseInsensitive() throws UnknownHostException {
        String host = host();
        InetAddress one = address("203.0.113.10");
        InetAddress two = address("203.0.113.11");

        try (PinnedHosts.Pin first = PinnedHosts.pin(host, new InetAddress[] {one})) {
            try (PinnedHosts.Pin second = PinnedHosts.pin(host.toUpperCase(), new InetAddress[] {two})) {
                assertThat(PinnedHosts.lookup(host)).hasValueSatisfying(found -> assertThat(found).containsExactlyInAnyOrder(one, two));
            }
            assertThat(PinnedHosts.lookup(host)).hasValueSatisfying(found -> assertThat(found).containsExactly(one));
        }
        assertThat(PinnedHosts.lookup(host)).isEmpty();
    }

    /** The service file names a provider the JVM can load; without it no name would ever be pinned. */
    private static boolean providerIsRegistered() {
        return java.util.ServiceLoader.load(java.net.spi.InetAddressResolverProvider.class, ClassLoader.getSystemClassLoader())
                .stream().anyMatch(provider -> provider.type() == PinnedResolverProvider.class);
    }
}
