package org.km.llmwiki.wiki;

import org.km.llmwiki.web.ApiResponse;
import org.km.llmwiki.wiki.KnowledgeGapService.KnowledgeGapItem;
import org.km.llmwiki.wiki.KnowledgeGapService.KnowledgeGapList;
import org.km.llmwiki.wiki.KnowledgeGapService.MarkKnowledgeGapRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知識缺口標記與清單（#749）。Ask 維持唯讀；標記是獨立的人觸發
 * mutation，清單為 pull-based 唯讀投影，dismiss 為人工忽略。
 * 不自動建 Proposal、不做被動 telemetry。
 */
@RestController
@RequestMapping("/api/v1/ask/knowledge-gaps")
public class KnowledgeGapController {

    private final KnowledgeGapService service;

    public KnowledgeGapController(KnowledgeGapService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<KnowledgeGapItem> mark(@RequestBody MarkKnowledgeGapRequest request) {
        return new ApiResponse<>(service.mark(request));
    }

    @GetMapping
    public ApiResponse<KnowledgeGapList> list() {
        return new ApiResponse<>(service.list());
    }

    @PostMapping("/{id}/dismiss")
    public ApiResponse<Void> dismiss(@PathVariable long id) {
        service.dismiss(id);
        return new ApiResponse<>(null);
    }
}
