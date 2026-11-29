package com.lexvay.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** The body of a request that is not an upload is bounded, so a caller cannot make the server read an unlimited one (SEC-4). */
class BodySizeFilterTest {

    private static final long LIMIT = 1_000;

    private final BodySizeFilter filter = new BodySizeFilter(LIMIT, new ProblemWriter(JsonMapper.builder().build()));

    /** A request whose length is not announced, as a chunked body is. */
    private static MockHttpServletRequest chunked(byte[] body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/anything") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContentType("application/json");
        request.setContent(body);
        return request;
    }

    private static MockHttpServletRequest announced(byte[] body, String contentType) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/anything");
        request.setContentType(contentType);
        request.setContent(body);
        return request;
    }

    @Test
    void aBodyThatAnnouncesMoreThanTheLimitIsAnsweredWith413AndNeverReachesTheEndpoint() throws Exception {
        var response = new MockHttpServletResponse();
        AtomicReference<Object> reached = new AtomicReference<>();

        filter.doFilter(announced(new byte[(int) LIMIT + 1], "application/json"), response, (req, res) -> reached.set(req));

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).contains("larger than " + LIMIT + " bytes");
        assertThat(reached.get()).isNull();
    }

    @Test
    void aBodyWithinTheLimitIsReadWhole() throws Exception {
        var response = new MockHttpServletResponse();
        AtomicReference<byte[]> read = new AtomicReference<>();
        FilterChain chain = (req, res) -> read.set(req.getInputStream().readAllBytes());

        filter.doFilter(announced(new byte[(int) LIMIT], "application/json"), response, chain);
        assertThat(read.get()).hasSize((int) LIMIT);
        filter.doFilter(chunked(new byte[(int) LIMIT]), response, chain);
        assertThat(read.get()).hasSize((int) LIMIT);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void aChunkedBodyIsCutOffWhenItPassesTheLimit() throws Exception {
        var response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> assertThatThrownBy(() -> req.getInputStream().readAllBytes())
                .isInstanceOf(IOException.class).hasMessageContaining("larger than " + LIMIT + " bytes");

        filter.doFilter(chunked(new byte[(int) LIMIT * 50]), response, chain);
    }

    @Test
    void aChunkedBodyIsCutOffByteByByteReadsToo() throws Exception {
        var response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> assertThatThrownBy(() -> {
            var in = req.getInputStream();
            while (in.read() >= 0) {
                // keeps reading until the bound stops it
            }
        }).isInstanceOf(IOException.class);

        filter.doFilter(chunked(new byte[(int) LIMIT * 2]), response, chain);
    }

    @Test
    void anUploadIsLeftToTheLimitOfTheMultipartResolver() throws Exception {
        var response = new MockHttpServletResponse();
        AtomicReference<Object> reached = new AtomicReference<>();

        filter.doFilter(announced(new byte[(int) LIMIT * 10], "multipart/form-data; boundary=x"), response, (req, res) -> reached.set(req));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(reached.get()).isNotNull();
    }

    @Test
    void aRequestWithoutABodyPassesUntouched() throws Exception {
        var response = new MockHttpServletResponse();
        AtomicReference<Object> reached = new AtomicReference<>();

        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/anything"), response, (req, res) -> reached.set(req));

        assertThat(reached.get()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }
}
