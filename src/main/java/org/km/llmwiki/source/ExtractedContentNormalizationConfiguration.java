package org.km.llmwiki.source;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
        ExtractedContentNormalizationProperties.class,
        ScannedPdfDetectionProperties.class,
        ExtractionResourceProperties.class,
        OcrProperties.class,
        WebClipProperties.class
})
class ExtractedContentNormalizationConfiguration {
}
