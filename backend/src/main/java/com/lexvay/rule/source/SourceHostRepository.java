package com.lexvay.rule.source;

import java.time.Duration;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What each host has been asked and told (RG-2, D-569, D-570): when it was last requested, how long it asked us to
 * wait, and its robots.txt. The table is shared by every tenant and every instance and the service's role has no
 * privilege on it: each method calls a SECURITY DEFINER function (SEC-5, D-795). Each runs in a transaction of its own,
 * which commits at once: the row lock that serialises the requests to a host is held for a few statements and never
 * across a fetch.
 */
@Repository
public class SourceHostRepository {

    /** A host's cached robots.txt: the status it answered with and its text (null unless the answer was 2xx). */
    public record CachedRobots(int status, String body) {
    }

    private final JdbcClient jdbc;

    public SourceHostRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Takes the next request slot of {@code host} when it is free, which is {@code minInterval} after the last request
     * and after any hold the host asked for; returns zero. Otherwise takes nothing and returns how long to wait.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Duration reserve(String host, Duration minInterval) {
        double waitSeconds = jdbc.sql("SELECT source_host_reserve(:host, :interval)")
                .param("host", host).param("interval", minInterval.toMillis() / 1000.0).query(Double.class).single();
        return waitSeconds > 0 ? Duration.ofMillis((long) Math.ceil(waitSeconds * 1000)) : Duration.ZERO;
    }

    /** Makes every request to {@code host} wait for {@code wait} from now, because the server asked for it (Retry-After). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void hold(String host, Duration wait) {
        jdbc.sql("SELECT source_host_hold(:host, :wait)").param("host", host).param("wait", wait.toMillis() / 1000.0).query().singleRow();
    }

    /** The robots.txt of {@code host} when it was fetched within {@code maxAge}. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<CachedRobots> freshRobots(String host, Duration maxAge) {
        return jdbc.sql("SELECT robots_status, robots_body FROM source_host_fresh_robots(:host, :age)")
                .param("host", host).param("age", maxAge.toSeconds())
                .query((rs, i) -> new CachedRobots(rs.getInt("robots_status"), rs.getString("robots_body"))).optional();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveRobots(String host, int status, String body) {
        jdbc.sql("SELECT source_host_save_robots(:host, :status, :body)")
                .param("host", host).param("status", status).param("body", body).query().singleRow();
    }
}
