package org.km.llmwiki.source;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 偵測已有頁面但可抽取文字不足、必須先進行 OCR 的 PDF。 */
@Component
public class ScannedPdfDetector {

    /** 逐頁偵測的頁數天花板；超過時不做混合型偵測（整份 NEED_OCR 路徑不受影響）。 */
    static final int MAX_PAGE_INSPECTION_PAGES = OcrProperties.ABSOLUTE_MAX_PAGES;

    private final ScannedPdfDetectionProperties properties;

    public ScannedPdfDetector(ScannedPdfDetectionProperties properties) {
        this.properties = properties;
    }

    public boolean requiresOcr(Path source, String mimeType, String fileName, String extractedContent) {
        if (!isPdf(mimeType, fileName) || textCharacterCount(extractedContent)
                >= properties.getMinimumTextCharacters()) {
            return false;
        }

        try (PDDocument document = Loader.loadPDF(source.toFile())) {
            return document.getNumberOfPages() > 0;
        } catch (IOException exception) {
            return false;
        }
    }

    public boolean isPdf(String mimeType, String fileName) {
        if ("application/pdf".equalsIgnoreCase(mimeType)) {
            return true;
        }
        return fileName != null && fileName.toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    public int minimumTextCharacters() {
        return properties.getMinimumTextCharacters();
    }

    /** 逐頁文字量與影像存在與否，供混合型 PDF 偵測與 OCR 組裝；無法讀取時回空清單。 */
    public List<PdfPageInfo> pageInfos(Path source) {
        try (PDDocument document = Loader.loadPDF(source.toFile())) {
            int pageCount = document.getNumberOfPages();
            if (pageCount == 0 || pageCount > MAX_PAGE_INSPECTION_PAGES) {
                return List.of();
            }
            PDFTextStripper stripper = new PDFTextStripper();
            List<PdfPageInfo> pages = new ArrayList<>(pageCount);
            for (int index = 0; index < pageCount; index++) {
                stripper.setStartPage(index + 1);
                stripper.setEndPage(index + 1);
                String text = stripper.getText(document);
                pages.add(new PdfPageInfo(index + 1, textCharacterCount(text),
                        hasImage(document.getPage(index)), text));
            }
            return List.copyOf(pages);
        } catch (IOException exception) {
            return List.of();
        }
    }

    private static boolean hasImage(PDPage page) {
        PDResources resources = page.getResources();
        if (resources == null) {
            return false;
        }
        for (COSName name : resources.getXObjectNames()) {
            try {
                PDXObject xObject = resources.getXObject(name);
                if (xObject instanceof PDImageXObject) {
                    return true;
                }
            } catch (IOException ignored) {
                // 單一資源讀取失敗不判定為影像頁；整份 NEED_OCR 路徑仍可承接。
            }
        }
        return false;
    }

    private static long textCharacterCount(String content) {
        return content.codePoints().filter(codePoint -> !Character.isWhitespace(codePoint)).count();
    }

    public record PdfPageInfo(int pageNo, long textCharacters, boolean hasImage, String text) {
    }
}
