package org.km.llmwiki.ai.answer;

/** Provider-neutral provenance projection; prompt serialization deliberately omits internal hashes. */
public sealed interface AnswerContextProvenance
        permits AnswerContextProvenance.Wiki, AnswerContextProvenance.Source {

    record Wiki(String title, String path, Integer revision, String publishedAt,
                String knowledgeId)
            implements AnswerContextProvenance {

        public Wiki(String title, String path, Integer revision) {
            this(title, path, revision, null, null);
        }

        public Wiki(String title, String path, Integer revision, String publishedAt) {
            this(title, path, revision, publishedAt, null);
        }

        public Wiki {
            if (title == null || title.isBlank()) {
                throw new IllegalArgumentException("wiki title must not be blank");
            }
            if (path == null) {
                throw new IllegalArgumentException("wiki path must not be null");
            }
            // #782: knowledgeId 僅供開啟閱讀入口組連結；空白視同缺席，前端不顯示假入口。
            knowledgeId = knowledgeId == null || knowledgeId.isBlank() ? null : knowledgeId.strip();
        }
    }

    record Source(String documentName, Long documentId, Long sourceChunkId, Integer chunkNo,
                  Integer pageNo, String section, String headingPath, String ingestedAt,
                  String textSource, Double ocrAverageConfidence)
            implements AnswerContextProvenance {

        public Source(String documentName, Long documentId, Long sourceChunkId, Integer chunkNo,
                      Integer pageNo, String section, String headingPath) {
            this(documentName, documentId, sourceChunkId, chunkNo, pageNo, section, headingPath,
                    null, null, null);
        }

        public Source(String documentName, Long documentId, Long sourceChunkId, Integer chunkNo,
                      Integer pageNo, String section, String headingPath, String ingestedAt) {
            this(documentName, documentId, sourceChunkId, chunkNo, pageNo, section, headingPath,
                    ingestedAt, null, null);
        }

        public Source {
            if (documentName == null || documentName.isBlank()
                    || documentId == null || sourceChunkId == null || chunkNo == null) {
                throw new IllegalArgumentException("source document and chunk provenance are required");
            }
        }
    }
}
