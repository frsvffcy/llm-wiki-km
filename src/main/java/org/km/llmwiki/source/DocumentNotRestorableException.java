package org.km.llmwiki.source;

/**
 * 移除復原（#786）的 typed 拒絕：文件未處於已移除狀態，或保留的
 * staged 檔案已不存在（保留期屆滿或遺失），皆 fail-closed 不改狀態。
 */
public class DocumentNotRestorableException extends RuntimeException {

    public enum Reason {
        NOT_DELETED,
        RETAINED_FILE_MISSING
    }

    private final Reason reason;

    public DocumentNotRestorableException(long documentId, Reason reason) {
        super("Document " + documentId + " is not restorable: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    public String errorCode() {
        return switch (reason) {
            case NOT_DELETED -> "DOCUMENT_NOT_DELETED";
            case RETAINED_FILE_MISSING -> "DOCUMENT_RESTORE_UNAVAILABLE";
        };
    }
}
