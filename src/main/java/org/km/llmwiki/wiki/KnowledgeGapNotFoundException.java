package org.km.llmwiki.wiki;

/** 缺口項目不存在或不在目前 workspace；不洩漏存在性（#749）。 */
public class KnowledgeGapNotFoundException extends RuntimeException {

    public KnowledgeGapNotFoundException(long id) {
        super("knowledge gap not found in active workspace: " + id);
    }
}
