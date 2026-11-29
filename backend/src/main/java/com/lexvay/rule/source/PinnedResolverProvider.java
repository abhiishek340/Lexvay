package com.lexvay.rule.source;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Registered with the JVM (META-INF/services) so that it is asked to resolve every host name. A host that a fetch has pinned
 * ({@link PinnedHosts}) resolves to its checked addresses; every other name, and every reverse lookup, is the JVM's own
 * resolver's answer, unchanged. It needs the application's classes on the system class path, which they are when the service
 * is started as {@code java -jar app.jar} from the extracted layers (see the Dockerfile) and under Maven's test runner.
 */
public final class PinnedResolverProvider extends InetAddressResolverProvider {

    @Override
    public InetAddressResolver get(Configuration configuration) {
        InetAddressResolver builtin = configuration.builtinResolver();
        return new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String host, LookupPolicy lookupPolicy) throws UnknownHostException {
                Optional<InetAddress[]> pinned = PinnedHosts.lookup(host);
                return pinned.isPresent() ? Stream.of(pinned.get()) : builtin.lookupByName(host, lookupPolicy);
            }

            @Override
            public String lookupByAddress(byte[] addr) throws UnknownHostException {
                return builtin.lookupByAddress(addr);
            }
        };
    }

    @Override
    public String name() {
        return "lexvay-pinned-hosts";
    }
}
