package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Where a source may be fetched from: the host and the path prefix, as the server will read the address (RG-2, SEC-4). */
class FetchScopeTest {

    private static final FetchScope RULES = new FetchScope(List.of("rules.example.test"), List.of("/rules/"));

    @ParameterizedTest(name = "{0} is read as {1}")
    @CsvSource({
            "https://rules.example.test/rules/a.pdf, /rules/a.pdf",
            "https://rules.example.test/rules/./a.pdf, /rules/a.pdf",
            "https://rules.example.test/rules/x/../a.pdf, /rules/a.pdf",
            "https://rules.example.test/rules/x/.., /rules/",
            "https://rules.example.test/rules/x/., /rules/x/",
            "https://rules.example.test/rules//a.pdf, /rules/a.pdf",
            "https://rules.example.test//rules///a.pdf, /rules/a.pdf",
            "https://rules.example.test/rules//../admin, /admin",
            "https://rules.example.test/rules///, /rules/",
            "https://rules.example.test, /",
            "https://rules.example.test/../../x, /x",
            "https://rules.example.test/rules/%2e%2e/admin, /admin",
            "https://rules.example.test/rules/%2E%2E/admin, /admin",
            "https://rules.example.test/rules/.%2e/admin, /admin",
            "https://rules.example.test/rules/..%2fadmin, /admin",
            "https://rules.example.test/rules/%2e%2e%2fadmin, /admin",
            "https://rules.example.test/rules/a/%2e%2e/%2e%2e/admin, /admin",
            "https://rules.example.test/rules/..%5cadmin, /admin"})
    void thePathIsReadTheWayAServerReadsIt(String url, String path) {
        assertThat(FetchScope.path(URI.create(url))).isEqualTo(path);
    }

    @ParameterizedTest(name = "{0} is outside /rules/")
    @ValueSource(strings = {
            "https://rules.example.test/rules/%2e%2e/admin",
            "https://rules.example.test/rules/%2E%2E/admin",
            "https://rules.example.test/rules/..%2fadmin",
            "https://rules.example.test/rules/%2e%2e%2fadmin",
            "https://rules.example.test/rules/..%5cadmin",
            "https://rules.example.test/rules/../admin",
            "https://rules.example.test/rules//../admin",
            "https://rules.example.test/rules/%2f/%2e%2e/admin"})
    void aPathWalkedOutOfThePrefixIsRefusedHoweverTheDotsAreWritten(String url) {
        assertThatThrownBy(() -> RULES.requireWithin(URI.create(url)))
                .isInstanceOf(FetchRejected.class).hasMessageContaining("/admin").hasMessageContaining("allowed paths");
    }

    @ParameterizedTest(name = "{0} is inside /rules/")
    @ValueSource(strings = {
            "https://rules.example.test/rules/a.pdf",
            "https://rules.example.test/rules/x/../a.pdf",
            "https://rules.example.test/rules/%2e%2e/rules/a.pdf",
            "https://rules.example.test/rules/section%20one.pdf"})
    void anAddressThatStaysInsideThePrefixIsAllowed(String url) {
        assertThatCode(() -> RULES.requireWithin(URI.create(url))).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0} is refused")
    @ValueSource(strings = {"https://other.example.test/rules/a.pdf", "https://RULES.EXAMPLE.TEST.evil.test/rules/a.pdf"})
    void anotherHostIsRefused(String url) {
        assertThatThrownBy(() -> RULES.requireWithin(URI.create(url))).isInstanceOf(FetchRejected.class).hasMessageContaining("allowed hosts");
    }

    @Test
    void theHostIsComparedInLowerCase() {
        assertThatCode(() -> RULES.requireWithin(URI.create("https://RULES.Example.test/rules/a.pdf"))).doesNotThrowAnyException();
    }
}
