package com.lexvay.rule.source;

import com.lexvay.rule.source.profile.UtahFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Serves a scripted sequence of answers at one address, one step per check, so that a test can replay what a source did
 * over time: a version of the page, a 304, a block page, a 503 with {@code Retry-After}. The answers come from synthetic
 * fixtures through the test fetcher, which opens no connection at all, so no Utah host, nor any other, is ever asked
 * (RG-3). The test drives the real job after each step, through the API and {@code JobRepository}, as production does.
 */
final class SourceReplay {

    /** One answer of the source. */
    record Step(HttpFetcher.Fetched answer) {

        /** A version of the page: 200 with the fixture's HTML. */
        static Step version(String fixture) {
            return html(UtahFixtures.html(fixture));
        }

        /** A version of the page given as HTML, for a fixture with one detail changed. */
        static Step html(String html) {
            return new Step(new HttpFetcher.Fetched(200, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8),
                    Validators.NONE, null));
        }

        /** The server answers the conditional request with 304 and no body. */
        static Step notModified() {
            return new Step(new HttpFetcher.Fetched(304, null, new byte[0], Validators.NONE, null));
        }

        /** A challenge page served with 200 where the page used to be. */
        static Step blockPage() {
            return version("block-page.html");
        }

        /** The server is busy and asks the monitor to wait. */
        static Step unavailable(Duration retryAfter) {
            return new Step(new HttpFetcher.Fetched(503, "text/plain", new byte[0], Validators.NONE, retryAfter));
        }
    }

    private final FakeHttpFetcher fetcher;
    private final String url;
    private final Deque<Step> script;

    SourceReplay(FakeHttpFetcher fetcher, String url, List<Step> steps) {
        this.fetcher = fetcher;
        this.url = url;
        this.script = new ArrayDeque<>(steps);
    }

    /** Makes the next step what the address answers, and returns it. The caller then runs the check. */
    Step serveNext() {
        Step step = script.removeFirst();
        fetcher.respond(url, step.answer());
        return step;
    }

    boolean finished() {
        return script.isEmpty();
    }
}
