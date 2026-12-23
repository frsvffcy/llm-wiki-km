package org.km.llmwiki.source;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 綁定已驗證位址的 HTTP/1.1 傳輸（#764）：直接連向
 * {@link WebClipFetcher} 驗證過的 IP，不重新解析主機名，杜絕
 * DNS rebinding 在驗證與連線之間換址。HTTPS 仍以原始主機名做
 * SNI 與憑證主機名驗證。請求只帶 Host／User-Agent／Accept，
 * 永不帶 Authorization／Cookie 或任何憑證；回應標頭與 body
 * 皆有界讀取，超限 typed 失敗。
 */
final class PinnedHttpWebClipTransport implements WebClipFetcher.Transport {

    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final String USER_AGENT = "llm-wiki-km-web-clip/1.0";

    @Override
    public WebClipFetcher.RawResponse exchange(URI uri, InetAddress pinnedAddress,
                                               Duration connectTimeout, Duration readTimeout,
                                               long maxBodyBytes) throws IOException {
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        int port = uri.getPort() >= 0 ? uri.getPort() : (https ? 443 : 80);
        try (Socket socket = connect(uri, pinnedAddress, port, https, connectTimeout, readTimeout)) {
            OutputStream out = socket.getOutputStream();
            out.write(buildRequest(uri).getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = new BufferedInputStream(socket.getInputStream());
            return parseResponse(in, maxBodyBytes);
        }
    }

    private Socket connect(URI uri, InetAddress pinnedAddress, int port, boolean https,
                           Duration connectTimeout, Duration readTimeout) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(pinnedAddress, port),
                Math.toIntExact(connectTimeout.toMillis()));
        socket.setSoTimeout(Math.toIntExact(readTimeout.toMillis()));
        if (!https) {
            return socket;
        }
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tls = (SSLSocket) factory.createSocket(socket, uri.getHost(), port, true);
        SSLParameters parameters = tls.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        // IP 字面主機不送 SNI；一般主機名送 SNI 並以其驗證憑證。
        if (!uri.getHost().contains(":")
                && PublicAddressPolicy.parseNumericHost(uri.getHost()).isEmpty()) {
            parameters.setServerNames(List.of(new SNIHostName(uri.getHost())));
        }
        tls.setSSLParameters(parameters);
        tls.setSoTimeout(Math.toIntExact(readTimeout.toMillis()));
        tls.startHandshake();
        return tls;
    }

    /** 請求組裝：不帶任何憑證標頭（測試鎖定）。 */
    static String buildRequest(URI uri) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty()
                ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path = path + "?" + uri.getRawQuery();
        }
        String host = uri.getHost().contains(":") ? "[" + uri.getHost() + "]" : uri.getHost();
        if (uri.getPort() >= 0) {
            host = host + ":" + uri.getPort();
        }
        return "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "User-Agent: " + USER_AGENT + "\r\n"
                + "Accept: text/html, application/xhtml+xml\r\n"
                + "Connection: close\r\n"
                + "\r\n";
    }

    static WebClipFetcher.RawResponse parseResponse(InputStream in, long maxBodyBytes)
            throws IOException {
        String statusLine = readLine(in, MAX_HEADER_BYTES);
        if (statusLine == null) {
            throw new IOException("empty response");
        }
        String[] statusParts = statusLine.split(" ", 3);
        if (statusParts.length < 2 || !statusParts[0].startsWith("HTTP/")) {
            throw new IOException("malformed status line");
        }
        int status;
        try {
            status = Integer.parseInt(statusParts[1]);
        } catch (NumberFormatException exception) {
            throw new IOException("malformed status code", exception);
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        int headerBytes = statusLine.length();
        String line;
        while ((line = readLine(in, MAX_HEADER_BYTES)) != null && !line.isEmpty()) {
            headerBytes += line.length() + 2;
            if (headerBytes > MAX_HEADER_BYTES) {
                throw WebClipException.resourceLimit();
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).strip();
            String value = line.substring(colon + 1).strip();
            headers.computeIfAbsent(name, key -> new ArrayList<>()).add(value);
        }
        byte[] body = readBody(in, headers, status, maxBodyBytes);
        return new WebClipFetcher.RawResponse(status, headers, body);
    }

    private static byte[] readBody(InputStream in, Map<String, List<String>> headers,
                                   int status, long maxBodyBytes) throws IOException {
        if (status == 204 || status == 304 || (status >= 100 && status < 200)) {
            return new byte[0];
        }
        String transferEncoding = firstHeader(headers, "Transfer-Encoding");
        if (transferEncoding != null
                && transferEncoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            return readChunked(in, maxBodyBytes);
        }
        String contentLength = firstHeader(headers, "Content-Length");
        if (contentLength != null) {
            long length;
            try {
                length = Long.parseLong(contentLength.strip());
            } catch (NumberFormatException exception) {
                throw new IOException("malformed content length", exception);
            }
            if (length < 0) {
                throw new IOException("malformed content length");
            }
            if (length > maxBodyBytes) {
                throw WebClipException.resourceLimit();
            }
            return readExactly(in, length);
        }
        return readBounded(in, maxBodyBytes);
    }

    private static byte[] readChunked(InputStream in, long maxBodyBytes) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in, 8192);
            if (sizeLine == null) {
                throw new IOException("truncated chunked body");
            }
            String sizeText = sizeLine.split(";", 2)[0].strip();
            long chunkSize;
            try {
                chunkSize = Long.parseLong(sizeText, 16);
            } catch (NumberFormatException exception) {
                throw new IOException("malformed chunk size", exception);
            }
            if (chunkSize < 0) {
                throw new IOException("malformed chunk size");
            }
            if (chunkSize == 0) {
                // 讀完 trailer 直到空行。
                String trailer;
                while ((trailer = readLine(in, 8192)) != null && !trailer.isEmpty()) {
                    // 忽略 trailer 內容
                }
                return body.toByteArray();
            }
            if (body.size() + chunkSize > maxBodyBytes) {
                throw WebClipException.resourceLimit();
            }
            body.write(readExactly(in, chunkSize));
            String crlf = readLine(in, 8192);
            if (crlf == null || !crlf.isEmpty()) {
                throw new IOException("malformed chunk terminator");
            }
        }
    }

    private static byte[] readExactly(InputStream in, long length) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long remaining = length;
        while (remaining > 0) {
            int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) {
                throw new IOException("truncated body");
            }
            body.write(buffer, 0, read);
            remaining -= read;
        }
        return body.toByteArray();
    }

    private static byte[] readBounded(InputStream in, long maxBodyBytes) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) >= 0) {
            if (body.size() + read > maxBodyBytes) {
                throw WebClipException.resourceLimit();
            }
            body.write(buffer, 0, read);
        }
        return body.toByteArray();
    }

    private static String readLine(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int previous = -1;
        int current;
        while ((current = in.read()) >= 0) {
            if (previous == '\r' && current == '\n') {
                byte[] bytes = line.toByteArray();
                return new String(bytes, 0, bytes.length - 1, StandardCharsets.ISO_8859_1);
            }
            line.write(current);
            if (line.size() > maxBytes) {
                throw WebClipException.resourceLimit();
            }
            previous = current;
        }
        if (line.size() == 0) {
            return null;
        }
        return line.toString(StandardCharsets.ISO_8859_1);
    }

    private static String firstHeader(Map<String, List<String>> headers, String name) {
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }
}
