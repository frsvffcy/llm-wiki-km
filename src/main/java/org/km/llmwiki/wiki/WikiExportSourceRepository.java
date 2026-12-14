package org.km.llmwiki.wiki;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

import static org.km.llmwiki.persistence.jooq.generated.Tables.DOCUMENT;

/** 匯出對照表所需的來源文件唯讀查詢（workspace-scoped）。 */
@Repository
public class WikiExportSourceRepository {

    private final DSLContext dsl;

    public WikiExportSourceRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    /** 來源文件匯出投影；archivePath 僅供後端定位，永不進匯出包。 */
    public record ExportSource(long documentId, String fileName, String originalFileName,
                               String archivePath, String sha256, String status) {
    }

    public List<ExportSource> findByIds(long workspaceId, Collection<Long> documentIds) {
        if (documentIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(DOCUMENT.ID, DOCUMENT.FILE_NAME, DOCUMENT.ORIGINAL_FILE_NAME,
                        DOCUMENT.ARCHIVE_PATH, DOCUMENT.SHA256, DOCUMENT.STATUS)
                .from(DOCUMENT)
                .where(DOCUMENT.WORKSPACE_ID.eq(Math.toIntExact(workspaceId)))
                .and(DOCUMENT.ID.in(documentIds.stream().map(Math::toIntExact).toList()))
                .orderBy(DOCUMENT.ID.asc())
                .fetch(record -> new ExportSource(
                        record.get(DOCUMENT.ID).longValue(),
                        record.get(DOCUMENT.FILE_NAME),
                        record.get(DOCUMENT.ORIGINAL_FILE_NAME),
                        record.get(DOCUMENT.ARCHIVE_PATH),
                        record.get(DOCUMENT.SHA256),
                        record.get(DOCUMENT.STATUS)));
    }
}
