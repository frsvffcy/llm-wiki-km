package org.km.llmwiki.source;

/**
 * 移除／復原共用的文件投影（#786）：復原需 sha256 重建重複群組不變量，
 * duplicateOfDocumentId 供判斷原屬重複群組位置。
 */
public record DocumentDeletionView(Long documentId, String sourcePath, String status,
                                   String sha256, Long duplicateOfDocumentId) {
}
