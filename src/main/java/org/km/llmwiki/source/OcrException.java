package org.km.llmwiki.source;

/** OCR typed 失敗（#760）：只攜帶穩定 code 與 operator-safe 繁中訊息。 */
public class OcrException extends RuntimeException {

    public enum Code {
        OCR_RESOURCE_LIMIT,
        OCR_ENGINE_UNAVAILABLE,
        OCR_FAILED
    }

    private final Code code;

    public OcrException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }

    static OcrException resourceLimit(String message) {
        return new OcrException(Code.OCR_RESOURCE_LIMIT, message);
    }

    static OcrException engineUnavailable() {
        return new OcrException(Code.OCR_ENGINE_UNAVAILABLE,
                "本機 OCR 引擎不可用，請確認 tesseract 已安裝且路徑設定正確");
    }

    static OcrException failed(String message) {
        return new OcrException(Code.OCR_FAILED, message);
    }
}
