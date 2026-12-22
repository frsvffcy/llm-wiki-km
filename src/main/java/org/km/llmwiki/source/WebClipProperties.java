package org.km.llmwiki.source;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 網頁剪藏（#764）有界擷取設定。剪藏是使用者明確觸發的 egress；
 * 所有上限皆有絕對天花板，設定只能調低（比照 bounded extraction 紀律），
 * 不得藉設定放寬 SSRF 防護或資源邊界。
 */
@ConfigurationProperties("app.inbox.web-clip")
public class WebClipProperties {

    public static final long ABSOLUTE_MAX_RESPONSE_BYTES = 50L * 1024 * 1024;
    public static final int ABSOLUTE_MAX_REDIRECTS = 10;
    public static final int ABSOLUTE_MAX_CONNECT_TIMEOUT_SECONDS = 30;
    public static final int ABSOLUTE_MAX_READ_TIMEOUT_SECONDS = 120;

    private long maxResponseBytes = 10L * 1024 * 1024;
    private int maxRedirects = 5;
    private int connectTimeoutSeconds = 5;
    private int readTimeoutSeconds = 20;

    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(long maxResponseBytes) {
        requireWithinCeiling("最大回應大小", maxResponseBytes, ABSOLUTE_MAX_RESPONSE_BYTES);
        this.maxResponseBytes = maxResponseBytes;
    }

    public int getMaxRedirects() {
        return maxRedirects;
    }

    public void setMaxRedirects(int maxRedirects) {
        requireWithinCeiling("最大重導向次數", maxRedirects, ABSOLUTE_MAX_REDIRECTS);
        this.maxRedirects = maxRedirects;
    }

    public int getConnectTimeoutSeconds() {
        return connectTimeoutSeconds;
    }

    public void setConnectTimeoutSeconds(int connectTimeoutSeconds) {
        requireWithinCeiling("連線逾時", connectTimeoutSeconds, ABSOLUTE_MAX_CONNECT_TIMEOUT_SECONDS);
        this.connectTimeoutSeconds = connectTimeoutSeconds;
    }

    public int getReadTimeoutSeconds() {
        return readTimeoutSeconds;
    }

    public void setReadTimeoutSeconds(int readTimeoutSeconds) {
        requireWithinCeiling("讀取逾時", readTimeoutSeconds, ABSOLUTE_MAX_READ_TIMEOUT_SECONDS);
        this.readTimeoutSeconds = readTimeoutSeconds;
    }

    private static void requireWithinCeiling(String label, long value, long ceiling) {
        if (value <= 0 || value > ceiling) {
            throw new IllegalArgumentException(
                    "網頁剪藏" + label + "必須介於 1 與 " + ceiling + " 之間");
        }
    }
}
