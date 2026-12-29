package org.km.llmwiki.source;

import org.springframework.stereotype.Component;

/**
 * Version 3 chunking policy（#795，production 預設）：與 v1 相同的標題／段落／頁面
 * 累積行為，差異僅在 TABLE block 獨立成 chunk 並依列切分至目標長度、每段重複
 * 表頭列與分隔列（caption 併入第一段），切點只在列邊界；單列加表頭本身超限時
 * 整列保留不切。既有文件須 explicit re-extraction 才換用本 policy 的 chunk。
 */
@Component
public class TableAwareChunkingPolicy extends SourceChunker {

    static final String CHUNK_POLICY_VERSION = "chunk-policy-v3-table-aware";

    public TableAwareChunkingPolicy(ExtractedContentNormalizer normalizer,
                                    NormalizationPolicyRegistry normalizationPolicies) {
        super(normalizer, normalizationPolicies);
    }

    @Override
    protected String policyVersion() {
        return CHUNK_POLICY_VERSION;
    }

    @Override
    protected boolean tableAware() {
        return true;
    }
}
