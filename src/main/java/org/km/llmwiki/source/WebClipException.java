package org.km.llmwiki.source;

import org.springframework.http.HttpStatus;

/**
 * 網頁剪藏 typed 失敗（#764）：只攜帶穩定 code 與 operator-safe 繁中訊息，
 * 不含目標主機解析細節、內部位址或原始例外。HTTP status 由 code 決定，
 * 由 {@code GlobalExceptionHandler} 投影為公開 ApiError。
 */
public class WebClipException extends RuntimeException {

    public enum Code {
        WEB_CLIP_INVALID_URL(HttpStatus.BAD_REQUEST, "網址格式不合法，僅接受公開網站的 http／https 網址"),
        WEB_CLIP_BLOCKED_TARGET(HttpStatus.FORBIDDEN, "目標位址不在允許的公開網路範圍，已拒絕連線"),
        WEB_CLIP_HTTP_ERROR(HttpStatus.UNPROCESSABLE_ENTITY, "目標網站回傳錯誤狀態，剪藏未完成"),
        WEB_CLIP_NOT_HTML(HttpStatus.UNPROCESSABLE_ENTITY, "目標內容不是 HTML 網頁，剪藏未完成"),
        WEB_CLIP_RESOURCE_LIMIT(HttpStatus.PAYLOAD_TOO_LARGE, "網頁內容超過剪藏大小或時間上限，剪藏未完成"),
        WEB_CLIP_FETCH_FAILED(HttpStatus.BAD_GATEWAY, "無法連線至目標網站，剪藏未完成");

        private final HttpStatus status;
        private final String publicMessage;

        Code(HttpStatus status, String publicMessage) {
            this.status = status;
            this.publicMessage = publicMessage;
        }

        public HttpStatus status() {
            return status;
        }

        public String publicMessage() {
            return publicMessage;
        }
    }

    private final Code code;

    public WebClipException(Code code) {
        super(code.publicMessage());
        this.code = code;
    }

    public Code code() {
        return code;
    }

    static WebClipException invalidUrl() {
        return new WebClipException(Code.WEB_CLIP_INVALID_URL);
    }

    static WebClipException blockedTarget() {
        return new WebClipException(Code.WEB_CLIP_BLOCKED_TARGET);
    }

    static WebClipException httpError() {
        return new WebClipException(Code.WEB_CLIP_HTTP_ERROR);
    }

    static WebClipException notHtml() {
        return new WebClipException(Code.WEB_CLIP_NOT_HTML);
    }

    static WebClipException resourceLimit() {
        return new WebClipException(Code.WEB_CLIP_RESOURCE_LIMIT);
    }

    static WebClipException fetchFailed() {
        return new WebClipException(Code.WEB_CLIP_FETCH_FAILED);
    }
}
