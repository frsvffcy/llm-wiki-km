package org.km.llmwiki.source;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * #764 網頁剪藏 SSRF 防護：以假解析器／假傳輸證明驗證與綁定，
 * 不依賴真實 DNS 或外網 socket（CI 與本機皆可跑）。
 */
@Tag("unit")
class WebClipFetcherTest {

    private static final byte[] HTML = """
            <!doctype html><html><head><title>範例</title></head>
            <body><p>剪藏內容 clip-token</p></body></html>
            """.getBytes(StandardCharsets.UTF_8);

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByName(literal);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static WebClipFetcher.RawResponse ok(byte[] body) {
        return new WebClipFetcher.RawResponse(200,
                Map.of("Content-Type", List.of("text/html; charset=utf-8")), body);
    }

    private WebClipFetcher fetcher(Map<String, List<InetAddress>> dns,
                                   WebClipFetcher.Transport transport) {
        return new WebClipFetcher(new WebClipProperties(),
                host -> {
                    List<InetAddress> addresses = dns.get(host);
                    if (addresses == null) {
                        throw new java.net.UnknownHostException(host);
                    }
                    return addresses;
                },
                transport);
    }

    @Test
    void fetchesPublicPageAndPinsValidatedAddress() throws Exception {
        AtomicReference<InetAddress> pinned = new AtomicReference<>();
        WebClipFetcher fetcher = fetcher(
                Map.of("example.com", List.of(ip("93.184.216.34"))),
                (uri, address, connect, read, max) -> {
                    pinned.set(address);
                    return ok(HTML);
                });

        WebClipFetcher.FetchedPage page = fetcher.fetch("https://example.com/article");

        assertThat(page.body()).isEqualTo(HTML);
        assertThat(page.finalUrl().toString()).isEqualTo("https://example.com/article");
        assertThat(pinned.get()).isEqualTo(ip("93.184.216.34"));
    }

    @Test
    void blocksNonPublicTargetsIncludingEncodedForms() throws Exception {
        WebClipFetcher fetcher = fetcher(
                Map.of(
                        "internal.example.com", List.of(ip("10.0.0.5")),
                        "mixed.example.com", List.of(ip("93.184.216.34"), ip("192.168.1.1")),
                        "metadata.example.com", List.of(ip("169.254.169.254"))),
                (uri, address, connect, read, max) -> ok(HTML));

        for (String url : List.of(
                "http://127.0.0.1/admin",
                "http://2130706433/admin",
                "http://0x7f000001/admin",
                "http://0177.0.0.1/admin",
                "http://127.1/admin",
                "http://[::1]/admin",
                "http://[::ffff:127.0.0.1]/admin",
                "http://internal.example.com/",
                "http://mixed.example.com/",
                "http://metadata.example.com/latest/meta-data/")) {
            assertThatThrownBy(() -> fetcher.fetch(url))
                    .as(url)
                    .isInstanceOf(WebClipException.class)
                    .extracting(e -> ((WebClipException) e).code())
                    .isEqualTo(WebClipException.Code.WEB_CLIP_BLOCKED_TARGET);
        }
    }

    @Test
    void rejectsInvalidUrlsAndUserinfo() throws Exception {
        WebClipFetcher fetcher = fetcher(Map.of(),
                (uri, address, connect, read, max) -> ok(HTML));

        for (String url : List.of(
                "ftp://example.com/file",
                "https://user:secret@example.com/",
                "https://99999999999/",
                "not a url",
                "https:///path-only")) {
            assertThatThrownBy(() -> fetcher.fetch(url))
                    .as(url)
                    .isInstanceOf(WebClipException.class)
                    .extracting(e -> ((WebClipException) e).code())
                    .isEqualTo(WebClipException.Code.WEB_CLIP_INVALID_URL);
        }
    }

    @Test
    void revalidatesEveryRedirectHop() throws Exception {
        List<String> visited = new ArrayList<>();
        WebClipFetcher fetcher = fetcher(
                Map.of("example.com", List.of(ip("93.184.216.34"))),
                (uri, address, connect, read, max) -> {
                    visited.add(uri.toString());
                    if (uri.getPath().equals("/start")) {
                        return new WebClipFetcher.RawResponse(302,
                                Map.of("Location", List.of("/final")), new byte[0]);
                    }
                    if (uri.getPath().equals("/to-internal")) {
                        return new WebClipFetcher.RawResponse(302,
                                Map.of("Location", List.of("http://127.0.0.1/admin")),
                                new byte[0]);
                    }
                    return ok(HTML);
                });

        assertThat(fetcher.fetch("https://example.com/start").finalUrl().getPath())
                .isEqualTo("/final");
        assertThatThrownBy(() -> fetcher.fetch("https://example.com/to-internal"))
                .isInstanceOf(WebClipException.class)
                .extracting(e -> ((WebClipException) e).code())
                .isEqualTo(WebClipException.Code.WEB_CLIP_BLOCKED_TARGET);
        assertThat(visited).doesNotContain("http://127.0.0.1/admin");
    }

    @Test
    void typedFailuresForHttpErrorNonHtmlAndOversize() throws Exception {
        Map<String, List<InetAddress>> dns =
                Map.of("example.com", List.of(ip("93.184.216.34")));

        WebClipFetcher notFound = fetcher(dns, (uri, address, connect, read, max) ->
                new WebClipFetcher.RawResponse(404,
                        Map.of("Content-Type", List.of("text/html")), HTML));
        assertThatThrownBy(() -> notFound.fetch("https://example.com/missing"))
                .extracting(e -> ((WebClipException) e).code())
                .isEqualTo(WebClipException.Code.WEB_CLIP_HTTP_ERROR);

        WebClipFetcher json = fetcher(dns, (uri, address, connect, read, max) ->
                new WebClipFetcher.RawResponse(200,
                        Map.of("Content-Type", List.of("application/json")),
                        "{}".getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> json.fetch("https://example.com/api"))
                .extracting(e -> ((WebClipException) e).code())
                .isEqualTo(WebClipException.Code.WEB_CLIP_NOT_HTML);

        WebClipFetcher disguised = fetcher(dns, (uri, address, connect, read, max) ->
                new WebClipFetcher.RawResponse(200,
                        Map.of("Content-Type", List.of("text/html")),
                        "plain text, not markup".getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> disguised.fetch("https://example.com/fake"))
                .extracting(e -> ((WebClipException) e).code())
                .isEqualTo(WebClipException.Code.WEB_CLIP_NOT_HTML);

        WebClipProperties small = new WebClipProperties();
        small.setMaxResponseBytes(16);
        WebClipFetcher oversize = new WebClipFetcher(small,
                host -> List.of(ip("93.184.216.34")),
                (uri, address, connect, read, max) -> ok(HTML));
        assertThatThrownBy(() -> oversize.fetch("https://example.com/big"))
                .extracting(e -> ((WebClipException) e).code())
                .isEqualTo(WebClipException.Code.WEB_CLIP_RESOURCE_LIMIT);
    }

    @Test
    void requestCarriesNoCredentialsAndResponseParsingIsBounded() throws Exception {
        String request = PinnedHttpWebClipTransport.buildRequest(
                URI.create("https://example.com/article?q=1"));
        assertThat(request).doesNotContainIgnoringCase("authorization");
        assertThat(request).doesNotContainIgnoringCase("cookie");
        assertThat(request).contains("Host: example.com");

        String chunked = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n"
                + "Transfer-Encoding: chunked\r\n\r\n"
                + "5\r\nhello\r\n0\r\n\r\n";
        WebClipFetcher.RawResponse parsed = PinnedHttpWebClipTransport.parseResponse(
                new ByteArrayInputStream(chunked.getBytes(StandardCharsets.ISO_8859_1)), 1024);
        assertThat(parsed.status()).isEqualTo(200);
        assertThat(new String(parsed.body(), StandardCharsets.UTF_8)).isEqualTo("hello");

        String oversize = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n"
                + "Content-Length: 99999\r\n\r\n";
        assertThatThrownBy(() -> PinnedHttpWebClipTransport.parseResponse(
                new ByteArrayInputStream(oversize.getBytes(StandardCharsets.ISO_8859_1)), 1024))
                .isInstanceOf(WebClipException.class)
                .extracting(e -> ((WebClipException) e).code())
                .isEqualTo(WebClipException.Code.WEB_CLIP_RESOURCE_LIMIT);
    }
}
