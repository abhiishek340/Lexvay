package com.lexvay.rule.source;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where a source may be fetched from: the hosts, and, when any path prefix is listed, the paths. Every hop of a fetch,
 * the first address and each redirect, must be within it (RG-2, D-567).
 */
public record FetchScope(List<String> allowedHosts, List<String> allowedPathPrefixes) {

    /** Only this host, any path: the scope of a robots.txt request. */
    public static FetchScope hostOnly(String host) {
        return new FetchScope(List.of(host), List.of());
    }

    /** The host of {@code url} as stored and compared: lower case, brackets kept on an IPv6 literal. */
    public static String hostOf(URI url) {
        return url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
    }

    /** @throws FetchRejected when the host or the path of {@code url} is not allowed */
    public void requireWithin(URI url) {
        String host = hostOf(url);
        if (!allowedHosts.contains(host)) {
            throw new FetchRejected("The address is on " + host + ", which is not one of the allowed hosts of this source");
        }
        String path = path(url);
        if (!allowedPathPrefixes.isEmpty() && allowedPathPrefixes.stream().noneMatch(path::startsWith)) {
            throw new FetchRejected("The path " + path + " is outside the allowed paths of this source");
        }
    }

    /**
     * The path as the server will see it, with {@code ./} and {@code ../} resolved so that a prefix cannot be walked out
     * of. The path is percent-decoded first, a backslash counts as a slash and a run of slashes is one: servers decode
     * {@code %2e%2e} and {@code %2f} and merge slashes before they resolve dot segments (SEC-4), so {@code /rules/%2e%2e/admin}
     * and {@code /rules//../admin} are {@code /admin}, and {@code //rules/a} is {@code /rules/a}.
     */
    static String path(URI url) {
        String decoded = url.getPath() == null ? "" : url.getPath().replace('\\', '/');
        String[] segments = (decoded.startsWith("/") ? decoded : "/" + decoded).split("/", -1);
        List<String> kept = new ArrayList<>();
        for (int i = 1; i < segments.length; i++) {
            boolean last = i == segments.length - 1;
            switch (segments[i]) {
                case "." -> {
                    if (last) {
                        kept.add("");
                    }
                }
                case ".." -> {
                    if (!kept.isEmpty()) {
                        kept.removeLast();
                    }
                    if (last) {
                        kept.add("");
                    }
                }
                case "" -> {
                    if (last) {
                        kept.add("");
                    }
                }
                default -> kept.add(segments[i]);
            }
        }
        return "/" + String.join("/", kept);
    }
}
