package org.km.llmwiki.source;

/** OCR typed 失敗（#760）：只攜帶穩定 code 與 operator-safe 繁中訊息。 */
public class OcrException extends RuntimeException {

    public enum Code {
        OCR_RESOURCE_LIMIT,
        OCR_ENGINE_UNAVAILABLE,
        // #801：語言包缺失／版本過舊是設定問題，與引擎缺席同屬
        // unavailable 類（維持 NEED_OCR 語意），不再誤分類 OCR_FAILED。
        OCR_LANGUAGE_UNAVAILABLE,
        OCR_ENGINE_VERSION_UNSUPPORTED,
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

    /** 引擎／語言／版本設定問題：呼叫端維持 NEED_OCR，不標 FAILED。 */
    boolean engineUnavailableClass() {
        return code == Code.OCR_ENGINE_UNAVAILABLE
                || code == Code.OCR_LANGUAGE_UNAVAILABLE
                || code == Code.OCR_ENGINE_VERSION_UNSUPPORTED;
    }

    static OcrException languageUnavailable(String language) {
        return new OcrException(Code.OCR_LANGUAGE_UNAVAILABLE,
                "本機 OCR 語言包不可用：找不到語言「" + language
                        + "」，請安裝對應語言包後以 tesseract --list-langs 確認");
    }

    static OcrException versionUnsupported() {
        return new OcrException(Code.OCR_ENGINE_VERSION_UNSUPPORTED,
                "本機 OCR 引擎版本過舊：需要 tesseract 4 以上，"
                        + "請升級後以 tesseract --version 確認");
    }

    static OcrException failed(String message) {
        return new OcrException(Code.OCR_FAILED, message);
    }
}
