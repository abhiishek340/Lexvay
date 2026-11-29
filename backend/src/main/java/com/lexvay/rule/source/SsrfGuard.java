package com.lexvay.rule.source;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/**
 * Keeps the server from being used to reach its own network (D-182). A rule source URL must be http or https and
 * every address its host resolves to must be a public one: loopback, link-local (which includes cloud metadata
 * services), private (RFC 1918), unique-local, carrier-grade NAT, "this network", reserved and multicast addresses are
 * refused, and so are IPv6 forms that carry an IPv4 address (NAT64 and 6to4). Used when a source is registered and again on every hop of every fetch, because a redirect or a changed
 * DNS record can lead somewhere else than the address that was checked first.
 */
@Component
public class SsrfGuard implements UrlPolicy {

    private final HostResolver resolver;

    public SsrfGuard(HostResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    public InetAddress[] allowedAddresses(URI url) {
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new FetchRejected("Only http and https addresses can be fetched");
        }
        String host = url.getHost();
        if (host == null || host.isBlank()) {
            throw new FetchRejected("The address has no host");
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new FetchRejected("The host " + host + " cannot be resolved", e);
        }
        for (InetAddress address : addresses) {
            if (isInternal(address)) {
                throw new FetchRejected("The host " + host + " resolves to an internal address, which is not fetched");
            }
        }
        return addresses;
    }

    static boolean isInternal(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return isInternalIpv4(bytes[0] & 0xFF, bytes[1] & 0xFF, bytes[2] & 0xFF);
        }
        if (((Inet6Address) address).isIPv4CompatibleAddress() || isNat64(bytes)) {
            return isInternal(embeddedIpv4(bytes, 12));
        }
        if (bytes[0] == 0x20 && bytes[1] == 0x02) {
            return isInternal(embeddedIpv4(bytes, 2));
        }
        return (bytes[0] & 0xFE) == 0xFC || isLocalUseNat64(bytes);
    }

    /** "This network", carrier-grade NAT, the IETF protocol block (an old cloud metadata address lives in it), the benchmarking block and the reserved class E. */
    private static boolean isInternalIpv4(int first, int second, int third) {
        return first == 0 || first >= 240 || (first == 100 && (second & 0xC0) == 64) || (first == 192 && second == 0 && third == 0)
                || (first == 198 && (second & 0xFE) == 18);
    }

    /** {@code 64:ff9b::/96}: a NAT64 gateway turns the address in the last four bytes into a request to that IPv4 address. */
    private static boolean isNat64(byte[] bytes) {
        return hasNat64Prefix(bytes) && IntStream.range(4, 12).allMatch(i -> bytes[i] == 0);
    }

    /** {@code 64:ff9b:1::/48}: a NAT64 prefix for local use, which is local by definition. */
    private static boolean isLocalUseNat64(byte[] bytes) {
        return hasNat64Prefix(bytes) && bytes[4] == 0 && bytes[5] == 1;
    }

    private static boolean hasNat64Prefix(byte[] bytes) {
        return bytes[0] == 0x00 && bytes[1] == 0x64 && (bytes[2] & 0xFF) == 0xFF && (bytes[3] & 0xFF) == 0x9B;
    }

    private static InetAddress embeddedIpv4(byte[] ipv6, int from) {
        try {
            return InetAddress.getByAddress(new byte[] {ipv6[from], ipv6[from + 1], ipv6[from + 2], ipv6[from + 3]});
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
