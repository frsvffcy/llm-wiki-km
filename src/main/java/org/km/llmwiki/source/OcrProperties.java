package org.km.llmwiki.source;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 本機 OCR（#760）opt-in 設定。預設關閉；開啟需使用者明示設定，
 * 因為這會啟動外部 {@code tesseract} binary（新能力面）。所有上限
 * 皆有絕對天花板，設定只能調低（比照 bounded extraction 紀律）。
 */
@ConfigurationProperties("app.extraction.ocr")
public class OcrProperties {

    // v2（#798）：預設 psm 6 → 3。複測證據：現代橫書 CER 較低、
    // 表格/表單 psm 6 漏辨近半內容（CER 0.48）、psm 3 近乎完整；
    // 直書文件兩者皆不可用（文件揭露限制）。
    public static final String POLICY_VERSION = "ocr-policy-v2";
    public static final int ABSOLUTE_MAX_PAGES = 1_000;
    public static final int ABSOLUTE_MAX_PAGE_TIMEOUT_SECONDS = 120;
    public static final int ABSOLUTE_MAX_TOTAL_TIMEOUT_SECONDS = 7_200;
    public static final long ABSOLUTE_MAX_RENDER_PIXELS = 100_000_000L;
    public static final int ABSOLUTE_MAX_DPI = 600;

    private boolean enabled = false;
    private String binaryPath = "tesseract";
    private String language = "chi_tra";
    private int dpi = 300;
    private int pageSegmentationMode = 3;
    private int maxPages = 200;
    private int pageTimeoutSeconds = 30;
    private int totalTimeoutSeconds = 1_800;
    private long maxRenderPixels = 40_000_000L;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBinaryPath() {
        return binaryPath;
    }

    public void setBinaryPath(String binaryPath) {
        if (binaryPath == null || binaryPath.isBlank()) {
            throw new IllegalArgumentException("OCR binary 路徑不得為空白");
        }
        this.binaryPath = binaryPath.strip();
    }

    public String getLanguage() {
        return language;
    }

    public void setLanguage(String language) {
        if (language == null || !language.matches("[A-Za-z0-9_+.-]+")) {
            throw new IllegalArgumentException("OCR 語言代碼格式不合法");
        }
        this.language = language;
    }

    public int getDpi() {
        return dpi;
    }

    public void setDpi(int dpi) {
        requireBetween("OCR 渲染 dpi", dpi, 72, ABSOLUTE_MAX_DPI);
        this.dpi = dpi;
    }

    public int getPageSegmentationMode() {
        return pageSegmentationMode;
    }

    public void setPageSegmentationMode(int pageSegmentationMode) {
        requireBetween("OCR page segmentation mode", pageSegmentationMode, 0, 13);
        this.pageSegmentationMode = pageSegmentationMode;
    }

    public int getMaxPages() {
        return maxPages;
    }

    public void setMaxPages(int maxPages) {
        requireBetween("OCR 頁數上限", maxPages, 1, ABSOLUTE_MAX_PAGES);
        this.maxPages = maxPages;
    }

    public int getPageTimeoutSeconds() {
        return pageTimeoutSeconds;
    }

    public void setPageTimeoutSeconds(int pageTimeoutSeconds) {
        requireBetween("OCR 單頁逾時秒數", pageTimeoutSeconds, 1,
                ABSOLUTE_MAX_PAGE_TIMEOUT_SECONDS);
        this.pageTimeoutSeconds = pageTimeoutSeconds;
    }

    public int getTotalTimeoutSeconds() {
        return totalTimeoutSeconds;
    }

    public void setTotalTimeoutSeconds(int totalTimeoutSeconds) {
        requireBetween("OCR 總逾時秒數", totalTimeoutSeconds, 1,
                ABSOLUTE_MAX_TOTAL_TIMEOUT_SECONDS);
        this.totalTimeoutSeconds = totalTimeoutSeconds;
    }

    public long getMaxRenderPixels() {
        return maxRenderPixels;
    }

    public void setMaxRenderPixels(long maxRenderPixels) {
        if (maxRenderPixels < 1 || maxRenderPixels > ABSOLUTE_MAX_RENDER_PIXELS) {
            throw new IllegalArgumentException(
                    "OCR 渲染像素上限必須介於 1 與 " + ABSOLUTE_MAX_RENDER_PIXELS + " 之間");
        }
        this.maxRenderPixels = maxRenderPixels;
    }

    private static void requireBetween(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + "必須介於 " + min + " 與 " + max + " 之間");
        }
    }
}
