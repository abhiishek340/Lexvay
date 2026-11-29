package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The real fetcher against a server on the loopback interface of this machine (nothing leaves it), with the address
 * policy replaced so that loopback is reachable. The policy itself is tested in {@link SsrfGuardTest}; here it is
 * only shown to be consulted on every hop.
 */
class JdkHttpFetcherTest {

    private static final MonitorSettings SETTINGS = new MonitorSettings("https://monitor.example.test/about", 0, "9.9.9");

    private static final InetAddress[] LOOPBACK = {InetAddress.getLoopbackAddress()};

    private HttpServer server;
    private String base;
    private final List<URI> checked = new ArrayList<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private JdkHttpFetcher fetcher() {
        return new JdkHttpFetcher(url -> {
            checked.add(url);
            return LOOPBACK;
        }, SETTINGS, new DnsPinning());
    }

    private HttpFetcher.FetchRequest get(String path) {
        return new HttpFetcher.FetchRequest(URI.create(base + path), new FetchScope(List.of("127.0.0.1"), List.of()), Validators.NONE);
    }

    private HttpFetcher.FetchRequest get(String path, FetchScope scope, Validators validators) {
        return new HttpFetcher.FetchRequest(URI.create(base + path), scope, validators);
    }

    private void serve(String path, int status, String contentType, byte[] body) {
        server.createContext(path, exchange -> reply(exchange, status, contentType, body));
    }

    private void redirect(String path, String location) {
        server.createContext(path, exchange -> {
            exchange.getResponseHeaders().add("Location", location);
            reply(exchange, 302, "text/plain", new byte[0]);
        });
    }

    private static void reply(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
        exchange.close();
    }

    @Test
    void returnsStatusContentTypeAndBody() {
        serve("/rules", 200, "text/html; charset=utf-8", "<p>Rule</p>".getBytes(StandardCharsets.UTF_8));

        var fetched = fetcher().fetch(get("/rules"));

        assertThat(fetched.status()).isEqualTo(200);
        assertThat(fetched.contentType()).isEqualTo("text/html; charset=utf-8");
        assertThat(new String(fetched.body(), StandardCharsets.UTF_8)).isEqualTo("<p>Rule</p>");
    }

    @Test
    void anErrorStatusIsReturnedNotThrown() {
        serve("/gone", 500, "text/plain", "oops".getBytes(StandardCharsets.UTF_8));

        assertThat(fetcher().fetch(get("/gone")).status()).isEqualTo(500);
    }

    @Test
    void redirectsAreFollowedAndEveryHopIsChecked() {
        redirect("/a", base + "/b");
        redirect("/b", "/c");
        serve("/c", 200, "text/plain", "final".getBytes(StandardCharsets.UTF_8));

        var fetched = fetcher().fetch(get("/a"));

        assertThat(new String(fetched.body(), StandardCharsets.UTF_8)).isEqualTo("final");
        assertThat(checked).extracting(URI::getPath).containsExactly("/a", "/b", "/c");
    }

    @Test
    void aFourthRedirectIsRefused() {
        redirect("/r0", "/r1");
        redirect("/r1", "/r2");
        redirect("/r2", "/r3");
        redirect("/r3", "/end");
        serve("/end", 200, "text/plain", "x".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> fetcher().fetch(get("/r0")))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("redirects more than 3 times");
        assertThat(fetcher().fetch(get("/r1")).status()).as("three redirects are allowed").isEqualTo(200);
    }

    @Test
    void aRedirectToAForbiddenAddressIsRefusedBeforeItIsFollowed() {
        redirect("/start", "/forbidden");
        serve("/forbidden", 200, "text/plain", "secret".getBytes(StandardCharsets.UTF_8));
        var refusing = new JdkHttpFetcher(url -> {
            if (url.getPath().equals("/forbidden")) {
                throw new FetchRejected("not allowed");
            }
            return LOOPBACK;
        }, SETTINGS, new DnsPinning());

        assertThatThrownBy(() -> refusing.fetch(get("/start")))
                .isInstanceOf(FetchRejected.class).hasMessage("not allowed");
    }

    @Test
    void theRealPolicyRefusesTheLoopbackServer() {
        serve("/rules", 200, "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        var guarded = new JdkHttpFetcher(new SsrfGuard(new SystemHostResolver()), SETTINGS, new DnsPinning());

        assertThatThrownBy(() -> guarded.fetch(get("/rules")))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("internal address");
    }

    @Test
    void aBodyOverTheCapIsRefusedAndOneAtTheCapIsRead() {
        byte[] atCap = new byte[JdkHttpFetcher.MAX_BODY_BYTES];
        byte[] overCap = new byte[JdkHttpFetcher.MAX_BODY_BYTES + 1];
        serve("/at", 200, "application/pdf", atCap);
        serve("/over", 200, "application/pdf", overCap);

        assertThat(fetcher().fetch(get("/at")).body()).hasSize(JdkHttpFetcher.MAX_BODY_BYTES);
        assertThatThrownBy(() -> fetcher().fetch(get("/over")))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("larger than 20 MB");
    }

    @Test
    void aServerThatCannotBeReachedIsRefusedWithAMessage() {
        server.stop(0);

        assertThatThrownBy(() -> fetcher().fetch(get("/rules")))
                .isInstanceOf(FetchRejected.class).hasMessageStartingWith("Could not fetch the address");
    }

    @Test
    void everyRequestNamesTheMonitorAndItsContact() {
        List<String> agents = new ArrayList<>();
        server.createContext("/rules", exchange -> {
            agents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
            reply(exchange, 200, "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        });
        redirect("/old", "/rules");

        fetcher().fetch(get("/old"));

        assertThat(agents).containsExactly("LexvayMonitor/9.9.9 (+https://monitor.example.test/about)");
    }

    @Test
    void validatorsAreSentAsAConditionalRequestAndA304IsReturnedNotThrown() {
        List<String> conditions = new ArrayList<>();
        server.createContext("/page", exchange -> {
            conditions.add(exchange.getRequestHeaders().getFirst("If-None-Match") + "|"
                    + exchange.getRequestHeaders().getFirst("If-Modified-Since"));
            exchange.getResponseHeaders().add("ETag", "\"v2\"");
            reply(exchange, 304, "text/plain", new byte[0]);
        });
        var scope = new FetchScope(List.of("127.0.0.1"), List.of());

        var fetched = fetcher().fetch(get("/page", scope, new Validators("\"v1\"", "Tue, 01 Dec 2026 10:00:00 GMT")));
        fetcher().fetch(get("/page", scope, Validators.NONE));

        assertThat(fetched.status()).isEqualTo(304);
        assertThat(fetched.validators().etag()).isEqualTo("\"v2\"");
        assertThat(conditions).containsExactly("\"v1\"|Tue, 01 Dec 2026 10:00:00 GMT", "null|null");
    }

    @Test
    void theServersValidatorsAndRetryAfterAreReturned() {
        server.createContext("/busy", exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "120");
            exchange.getResponseHeaders().add("Last-Modified", "Mon, 30 Nov 2026 08:00:00 GMT");
            reply(exchange, 503, "text/plain", "busy".getBytes(StandardCharsets.UTF_8));
        });

        var fetched = fetcher().fetch(get("/busy"));

        assertThat(fetched.status()).isEqualTo(503);
        assertThat(fetched.retryAfter()).isEqualTo(Duration.ofSeconds(120));
        assertThat(fetched.validators()).isEqualTo(new Validators(null, "Mon, 30 Nov 2026 08:00:00 GMT"));
    }

    @Test
    void retryAfterIsASecondsCountOrADateAndNothingElse() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");

        assertThat(JdkHttpFetcher.parseRetryAfter("90", now)).contains(Duration.ofSeconds(90));
        assertThat(JdkHttpFetcher.parseRetryAfter(" 0 ", now)).contains(Duration.ZERO);
        assertThat(JdkHttpFetcher.parseRetryAfter("Tue, 01 Dec 2026 10:05:00 GMT", now)).contains(Duration.ofMinutes(5));
        assertThat(JdkHttpFetcher.parseRetryAfter("Tue, 01 Dec 2026 09:00:00 GMT", now)).as("a date in the past").contains(Duration.ZERO);
        assertThat(JdkHttpFetcher.parseRetryAfter("soon", now)).isEmpty();
        assertThat(JdkHttpFetcher.parseRetryAfter("-5", now)).isEmpty();
        assertThat(JdkHttpFetcher.parseRetryAfter("99999999999", now)).isEmpty();
    }

    @Test
    void aRedirectToAnotherHostIsRefusedBeforeItIsFollowed() {
        redirect("/start", "http://localhost:" + server.getAddress().getPort() + "/elsewhere");
        serve("/elsewhere", 200, "text/plain", "x".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> fetcher().fetch(get("/start")))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("localhost").hasMessageContaining("allowed hosts");
    }

    @Test
    void everyHopAndTheFinalAddressMustMatchAnAllowedPath() {
        var scope = new FetchScope(List.of("127.0.0.1"), List.of("/rules/"));
        redirect("/rules/a", "/rules/b");
        serve("/rules/b", 200, "text/plain", "inside".getBytes(StandardCharsets.UTF_8));
        redirect("/rules/out", "/private/x");
        serve("/private/x", 200, "text/plain", "outside".getBytes(StandardCharsets.UTF_8));
        redirect("/rules/up", "/rules/../private/x");
        serve("/start", 200, "text/plain", "x".getBytes(StandardCharsets.UTF_8));

        assertThat(fetcher().fetch(get("/rules/a", scope, Validators.NONE)).status()).isEqualTo(200);
        assertThatThrownBy(() -> fetcher().fetch(get("/rules/out", scope, Validators.NONE)))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("/private/x").hasMessageContaining("allowed paths");
        assertThatThrownBy(() -> fetcher().fetch(get("/rules/up", scope, Validators.NONE)))
                .as("a path walked out of the prefix with ..").isInstanceOf(FetchRejected.class).hasMessageContaining("allowed paths");
        assertThatThrownBy(() -> fetcher().fetch(get("/start", scope, Validators.NONE)))
                .as("the first address is a hop too").isInstanceOf(FetchRejected.class).hasMessageContaining("/start");
    }

    /**
     * The chain a board's site was seen to answer with (SEC-4): the first address redirects to another host, which redirects to
     * a path that begins with a double slash. Both names are this machine; the point is that each hop is judged on its own.
     * The server is a plain socket and not the JDK's {@code HttpServer}, which answers 400 to a request target that begins with
     * {@code //} on Linux and 200 on macOS: it would have judged the hop, and the test is about the fetcher's.
     */
    @Test
    void aRedirectChainThatChangesHostAndThenUsesADoubleSlashIsCheckedAtEveryHop() throws IOException {
        try (RawServer raw = new RawServer()) {
            String other = "http://localhost:" + raw.port();
            raw.redirect("/start", other + "/dopl");
            raw.redirect("/dopl", other + "//wp-content/files/a.pdf");
            var scope = new FetchScope(List.of("127.0.0.1", "localhost"), List.of("/start", "/dopl", "/wp-content/"));

            var fetched = fetcher().fetch(new HttpFetcher.FetchRequest(URI.create("http://127.0.0.1:" + raw.port() + "/start"), scope, Validators.NONE));

            assertThat(fetched.status()).isEqualTo(200);
            assertThat(new String(fetched.body(), StandardCharsets.UTF_8)).isEqualTo("inside");
            assertThat(checked).extracting(URI::getHost).containsExactly("127.0.0.1", "localhost", "localhost");
            assertThat(checked).extracting(URI::getPath).containsExactly("/start", "/dopl", "//wp-content/files/a.pdf");
            assertThat(raw.requestTargets()).as("the double slash is sent as it was written").containsExactly("/start", "/dopl", "//wp-content/files/a.pdf");
        }
    }

    /** Answers every request on the loopback interface from its request line alone: a redirect it was told of, or 200 "inside". */
    private static final class RawServer implements AutoCloseable {

        private final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final Map<String, String> redirects = new java.util.concurrent.ConcurrentHashMap<>();
        private final List<String> targets = new java.util.concurrent.CopyOnWriteArrayList<>();

        RawServer() throws IOException {
            Thread.ofVirtual().start(this::serve);
        }

        int port() {
            return socket.getLocalPort();
        }

        void redirect(String target, String location) {
            redirects.put(target, location);
        }

        List<String> requestTargets() {
            return List.copyOf(targets);
        }

        private void serve() {
            while (!socket.isClosed()) {
                try (Socket client = socket.accept()) {
                    var in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                    String requestLine = in.readLine();
                    for (String header = in.readLine(); header != null && !header.isEmpty(); header = in.readLine()) {
                        // The headers are not needed.
                    }
                    String target = requestLine.split(" ")[1];
                    targets.add(target);
                    String location = redirects.get(target);
                    String answer = location != null
                            ? "HTTP/1.1 302 Found\r\nLocation: " + location + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            : "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 6\r\nConnection: close\r\n\r\ninside";
                    client.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
                } catch (IOException | RuntimeException closedOrBroken) {
                    // The test closes the socket; a broken connection ends that request only.
                }
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    @Test
    void theHostThatTheChainChangesToMustBeAllowedToo() {
        String other = "http://localhost:" + server.getAddress().getPort();
        redirect("/start", other + "/dopl");
        serve("/dopl", 200, "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        var scope = new FetchScope(List.of("127.0.0.1"), List.of());

        assertThatThrownBy(() -> fetcher().fetch(get("/start", scope, Validators.NONE)))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("localhost").hasMessageContaining("allowed hosts");
    }

    @Test
    void aDoubleSlashDoesNotLetAHopOutOfItsPrefix() {
        String other = "http://localhost:" + server.getAddress().getPort();
        var hosts = List.of("127.0.0.1", "localhost");
        serve("/", 200, "text/plain", "outside".getBytes(StandardCharsets.UTF_8));
        redirect("/start", other + "/dopl/a");
        redirect("/dopl/a", other + "//dopl//../admin");
        redirect("/second", other + "//admin");

        assertThatThrownBy(() -> fetcher().fetch(get("/start", new FetchScope(hosts, List.of("/start", "/dopl/")), Validators.NONE)))
                .as("a server that merges the slashes reads /admin").isInstanceOf(FetchRejected.class)
                .hasMessageContaining("/admin").hasMessageContaining("allowed paths");
        assertThatThrownBy(() -> fetcher().fetch(get("/second", new FetchScope(hosts, List.of("/second", "/dopl/")), Validators.NONE)))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("allowed paths");
    }

    /**
     * SEC-14, DNS rebinding: the policy checked one address and the name answers otherwise when the client connects (here it
     * does not answer at all). The request goes to the address that was checked.
     */
    @Test
    void theConnectionGoesToTheCheckedAddressWhateverTheNameResolvesToLater() {
        String host = "rebind-" + java.util.UUID.randomUUID() + ".test";
        serve("/rules", 200, "text/plain", "reached".getBytes(StandardCharsets.UTF_8));
        var request = new HttpFetcher.FetchRequest(URI.create("http://" + host + ":" + server.getAddress().getPort() + "/rules"),
                new FetchScope(List.of(host), List.of()), Validators.NONE);

        var fetched = fetcher().fetch(request);

        assertThat(new String(fetched.body(), StandardCharsets.UTF_8)).isEqualTo("reached");
        assertThat(PinnedHosts.lookup(host)).as("the pin is released with the request").isEmpty();
    }

    @Test
    void everyHopOfARedirectIsPinnedToItsOwnCheckedAddresses() {
        String first = "hop-one-" + java.util.UUID.randomUUID() + ".test";
        String second = "hop-two-" + java.util.UUID.randomUUID() + ".test";
        int port = server.getAddress().getPort();
        redirect("/start", "http://" + second + ":" + port + "/end");
        serve("/end", 200, "text/plain", "end".getBytes(StandardCharsets.UTF_8));
        var request = new HttpFetcher.FetchRequest(URI.create("http://" + first + ":" + port + "/start"),
                new FetchScope(List.of(first, second), List.of()), Validators.NONE);

        assertThat(new String(fetcher().fetch(request).body(), StandardCharsets.UTF_8)).isEqualTo("end");
        assertThat(checked).extracting(URI::getHost).containsExactly(first, second);
    }

    /** SEC-14: a JVM without the pinned resolver would resolve every host a second time, unpinned, and say nothing; it fetches nothing instead. */
    @Test
    void nothingIsFetchedWhereDnsPinningIsNotInForce() {
        serve("/rules", 200, "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        var unpinned = new JdkHttpFetcher(url -> {
            checked.add(url);
            return LOOPBACK;
        }, SETTINGS, new DnsPinning(false));

        assertThatThrownBy(() -> unpinned.fetch(get("/rules")))
                .isInstanceOf(FetchRejected.class).hasMessage(DnsPinning.NOT_ACTIVE).hasMessageContaining("extracted layers");
        assertThat(checked).as("not even the address policy was asked").isEmpty();
    }
}
