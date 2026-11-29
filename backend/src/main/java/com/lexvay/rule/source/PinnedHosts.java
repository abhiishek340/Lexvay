package com.lexvay.rule.source;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The addresses a fetch in progress has been allowed to connect to (SEC-14). {@link SsrfGuard} resolves the host of a URL and
 * checks every address; the HTTP client then resolves the name again to connect, and a name that answers differently the
 * second time (DNS rebinding) would lead where the check never looked. While a request is in flight its host is pinned to the
 * checked addresses, and {@link PinnedResolverProvider}, which the JVM asks to resolve every name, answers the pinned ones.
 * Pins are per request and are counted, so two requests to one host at once each keep their own; a host with no request in
 * flight resolves as it always does. Names that are not pinned never pass through here.
 */
public final class PinnedHosts {

    private static final Map<String, List<Pin>> PINS = new HashMap<>();

    private PinnedHosts() {
    }

    /** A host held to its checked addresses until it is closed. */
    public static final class Pin implements AutoCloseable {

        private final String host;
        private final InetAddress[] addresses;

        private Pin(String host, InetAddress[] addresses) {
            this.host = host;
            this.addresses = addresses.clone();
        }

        @Override
        public void close() {
            synchronized (PINS) {
                List<Pin> pins = PINS.get(host);
                if (pins != null && pins.remove(this) && pins.isEmpty()) {
                    PINS.remove(host);
                }
            }
        }
    }

    /** Holds {@code host} to {@code addresses} until the returned pin is closed. */
    public static Pin pin(String host, InetAddress[] addresses) {
        String key = key(host);
        Pin pin = new Pin(key, addresses);
        synchronized (PINS) {
            PINS.computeIfAbsent(key, k -> new ArrayList<>()).add(pin);
        }
        return pin;
    }

    /** The addresses {@code host} is pinned to: those of every request in flight for it, each of which was checked. */
    static Optional<InetAddress[]> lookup(String host) {
        synchronized (PINS) {
            List<Pin> pins = PINS.get(key(host));
            if (pins == null) {
                return Optional.empty();
            }
            Set<InetAddress> all = new LinkedHashSet<>();
            pins.forEach(pin -> all.addAll(List.of(pin.addresses)));
            return Optional.of(all.toArray(new InetAddress[0]));
        }
    }

    private static String key(String host) {
        return host.toLowerCase(Locale.ROOT);
    }
}
