package org.km.llmwiki.source;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 網頁剪藏擷取（#764）：SSRF 防護為核心的有界 HTML 擷取。
 *
 * <p>每一跳（含初始 URL 與每次重導向）都重新驗證：僅 http/https、
 * 拒絕 URL 內嵌 userinfo、主機數字編碼還原後判定、DNS 解析出的
 * <em>每一個</em>位址都必須是公開位址（任一非公開即整體拒絕，
 * fail-closed），並把連線綁定在已驗證的位址上以防 DNS rebinding
 * 在驗證與連線之間換址。請求不帶 Authorization／Cookie 或任何憑證。
 * 回應僅接受 HTML（Content-Type 驗證＋內容嗅探），大小與逾時有界；
 * 失敗一律 typed {@link WebClipException}，不產生空殼內容。</p>
 */
@Component
public class WebClipFetcher {

    /** 主機解析 seam：測試注入假解析器，不依賴真實 DNS。 */
    @FunctionalInterface
    public interface HostResolver {
        List<InetAddress> resolve(String host) throws UnknownHostException;
    }

    /**
     * 已綁定位址的單跳傳輸 seam：實作必須連向 {@code pinnedAddress}
     * （不得自行重新解析主機名），TLS 仍以 {@code uri} 主機名做 SNI 與
     * 憑證主機名驗證。回應 body 由實作以 {@code maxBodyBytes} 有界讀取，
     * 超限丟 {@link WebClipException} resource limit。
     */
    @FunctionalInterface
    public interface Transport {
        RawResponse exchange(URI uri, InetAddress pinnedAddress,
                             Duration connectTimeout, Duration readTimeout,
                             long maxBodyBytes) throws IOException;
    }

    public record RawResponse(int status, Map<String, List<String>> headers, byte[] body) {
        String firstHeader(String name) {
            if (headers == null) {
                return null;
            }
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)
                        && entry.getValue() != null && !entry.getValue().isEmpty()) {
                    return entry.getValue().get(0);
                }
            }
            return null;
        }
    }

    public record FetchedPage(URI finalUrl, byte[] body, String contentType) {
    }

    private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);
    private static final Set<String> HTML_CONTENT_TYPES =
            Set.of("text/html", "application/xhtml+xml");
    private static final int SNIFF_WINDOW_BYTES = 1024;

    private final WebClipProperties properties;
    private final HostResolver resolver;
    private final Transport transport;

    @Autowired
    public WebClipFetcher(WebClipProperties properties) {
        this(properties,
                host -> List.of(InetAddress.getAllByName(host)),
                new PinnedHttpWebClipTransport());
    }

    WebClipFetcher(WebClipProperties properties, HostResolver resolver, Transport transport) {
        this.properties = properties;
        this.resolver = resolver;
        this.transport = transport;
    }

    public FetchedPage fetch(String rawUrl) {
        URI current = parseAndValidateUrl(rawUrl);
        for (int hop = 0; ; hop++) {
            InetAddress pinned = resolveAndValidate(current);
            RawResponse response;
            try {
                response = transport.exchange(current, pinned,
                        Duration.ofSeconds(properties.getConnectTimeoutSeconds()),
                        Duration.ofSeconds(properties.getReadTimeoutSeconds()),
                        properties.getMaxResponseBytes());
            } catch (WebClipException exception) {
                throw exception;
            } catch (IOException exception) {
                throw WebClipException.fetchFailed();
            }
            if (REDIRECT_STATUSES.contains(response.status())) {
                if (hop >= properties.getMaxRedirects()) {
                    throw WebClipException.resourceLimit();
                }
                String location = response.firstHeader("Location");
                if (location == null || location.isBlank()) {
                    throw WebClipException.httpError();
                }
                current = parseAndValidateUrl(current.resolve(location.strip()).toString());
                continue;
            }
            if (response.status() != 200) {
                throw WebClipException.httpError();
            }
            String contentType = requireHtml(response);
            return new FetchedPage(current, response.body(), contentType);
        }
    }

    private URI parseAndValidateUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.length() > 4096) {
            throw WebClipException.invalidUrl();
        }
        URI uri;
        try {
            uri = new URI(rawUrl.strip());
        } catch (URISyntaxException exception) {
            throw WebClipException.invalidUrl();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw WebClipException.invalidUrl();
        }
        if (uri.getUserInfo() != null) {
            throw WebClipException.invalidUrl();
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            // URI 對少段數字主機（如 127.1）回傳 null host；自 authority
            // 還原數字編碼並正規化為點分四段，後續判定與連線一致。
            uri = normalizeNumericAuthority(uri);
            host = uri.getHost();
            if (host == null || host.isBlank()) {
                throw WebClipException.invalidUrl();
            }
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            throw WebClipException.invalidUrl();
        }
        return uri;
    }

    private URI normalizeNumericAuthority(URI uri) {
        String authority = uri.getRawAuthority();
        if (authority == null) {
            throw WebClipException.invalidUrl();
        }
        String hostPart = authority;
        int port = -1;
        int colon = authority.lastIndexOf(':');
        if (colon > 0) {
            try {
                port = Integer.parseInt(authority.substring(colon + 1));
                hostPart = authority.substring(0, colon);
            } catch (NumberFormatException exception) {
                throw WebClipException.invalidUrl();
            }
        }
        Optional<InetAddress> numeric = PublicAddressPolicy.parseNumericHost(hostPart);
        if (numeric.isEmpty()) {
            throw WebClipException.invalidUrl();
        }
        try {
            return new URI(uri.getScheme(), null, numeric.get().getHostAddress(), port,
                    uri.getPath(), uri.getQuery(), null);
        } catch (URISyntaxException exception) {
            throw WebClipException.invalidUrl();
        }
    }

    private InetAddress resolveAndValidate(URI uri) {
        String host = uri.getHost();
        List<InetAddress> addresses;
        Optional<InetAddress> numeric = PublicAddressPolicy.parseNumericHost(host);
        if (numeric.isPresent()) {
            addresses = List.of(numeric.get());
        } else if (PublicAddressPolicy.looksNumeric(host)) {
            // 數字形狀但超出位址範圍：不交給 DNS 猜測，直接拒絕。
            throw WebClipException.invalidUrl();
        } else if (host.contains(":")) {
            // IPv6 字面位址（URI 已去括號）：不經 DNS。
            try {
                addresses = List.of(InetAddress.getByName(host));
            } catch (UnknownHostException exception) {
                throw WebClipException.invalidUrl();
            }
        } else {
            try {
                addresses = resolver.resolve(host);
            } catch (UnknownHostException exception) {
                throw WebClipException.fetchFailed();
            }
        }
        if (addresses == null || addresses.isEmpty()) {
            throw WebClipException.fetchFailed();
        }
        for (InetAddress address : addresses) {
            if (!PublicAddressPolicy.isPublic(address)) {
                throw WebClipException.blockedTarget();
            }
        }
        return addresses.get(0);
    }

    private String requireHtml(RawResponse response) {
        String contentType = response.firstHeader("Content-Type");
        if (contentType == null) {
            throw WebClipException.notHtml();
        }
        String mediaType = contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (!HTML_CONTENT_TYPES.contains(mediaType)) {
            throw WebClipException.notHtml();
        }
        byte[] body = response.body();
        if (body == null || body.length == 0) {
            throw WebClipException.notHtml();
        }
        if (body.length > properties.getMaxResponseBytes()) {
            throw WebClipException.resourceLimit();
        }
        if (!looksLikeHtml(body)) {
            throw WebClipException.notHtml();
        }
        return mediaType;
    }

    /** 內容嗅探：跳過 BOM／空白後須以標記開頭，且視窗內含 html 或 doctype。 */
    private static boolean looksLikeHtml(byte[] body) {
        int start = 0;
        if (body.length >= 3
                && (body[0] & 0xFF) == 0xEF && (body[1] & 0xFF) == 0xBB && (body[2] & 0xFF) == 0xBF) {
            start = 3;
        }
        while (start < body.length && Character.isWhitespace((char) (body[start] & 0xFF))) {
            start++;
        }
        if (start >= body.length || body[start] != '<') {
            return false;
        }
        int window = Math.min(body.length, start + SNIFF_WINDOW_BYTES);
        String head = new String(body, start, window - start, StandardCharsets.ISO_8859_1)
                .toLowerCase(Locale.ROOT);
        return head.contains("<html") || head.contains("<!doctype html")
                || head.contains("<head") || head.contains("<body");
    }
}
