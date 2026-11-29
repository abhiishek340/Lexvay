package com.lexvay.rule.source;

import java.net.InetAddress;
import java.net.URI;

/** Decides whether the server may connect to a URL. {@link SsrfGuard} is the production policy. */
public interface UrlPolicy {

    /**
     * The addresses the host of {@code url} resolves to, every one of them allowed. A fetch connects to these addresses and to
     * no others ({@link PinnedHosts}), so a name that resolves differently a moment later cannot lead somewhere else.
     *
     * @throws FetchRejected when {@code url} must not be fetched
     */
    InetAddress[] allowedAddresses(URI url);

    /** @throws FetchRejected when {@code url} must not be fetched */
    default void requireAllowed(URI url) {
        allowedAddresses(url);
    }
}
