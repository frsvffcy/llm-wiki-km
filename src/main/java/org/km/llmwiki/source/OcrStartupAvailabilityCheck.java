package org.km.llmwiki.source;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 啟動回饋（#801）：OCR 啟用時偵測引擎版本與語言包，缺席寫 log 警告，
 * 讓「未啟用／binary 缺席／語言缺失」在啟動當下可區分。不阻擋啟動，
 * 掃描 PDF 維持 NEED_OCR 的 fail-closed 語意不變。
 */
@Component
public class OcrStartupAvailabilityCheck implements ApplicationRunner {

    private final TesseractOcrService ocrService;

    public OcrStartupAvailabilityCheck(TesseractOcrService ocrService) {
        this.ocrService = ocrService;
    }

    @Override
    public void run(ApplicationArguments args) {
        ocrService.logStartupAvailability();
    }
}
