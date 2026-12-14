package dev.rota.bootstrap;

import dev.rota.application.IngestKnowledge;
import dev.rota.application.KnowledgeHit;
import dev.rota.application.SearchKnowledge;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Policy knowledge base (P24, profile {@code rag}; rota.yaml {@code ingestKnowledge}, {@code searchKnowledge}).
 * Ingest reads fixtures/policies, chunks, embeds locally and stores in pgvector (idempotent); search returns the
 * closest chunks with their similarity score. Bad q/k -> 400 invalid_parameter (ApiExceptionHandler).
 */
@RestController
@Profile("rag")
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    private final IngestKnowledge ingestKnowledge;
    private final SearchKnowledge searchKnowledge;

    public KnowledgeController(IngestKnowledge ingestKnowledge, SearchKnowledge searchKnowledge) {
        this.ingestKnowledge = ingestKnowledge;
        this.searchKnowledge = searchKnowledge;
    }

    @PostMapping("/ingest")
    public IngestKnowledge.Result ingest() {
        return ingestKnowledge.ingest();
    }

    @GetMapping("/search")
    public SearchResults search(@RequestParam("q") @NotBlank @Size(max = SearchKnowledge.MAX_QUERY_CHARS) String q,
                                @RequestParam(value = "k", defaultValue = "5") @Min(1) @Max(SearchKnowledge.MAX_K) int k) {
        return new SearchResults(q.strip(), k, searchKnowledge.search(q, k));
    }

    public record SearchResults(String query, int k, List<KnowledgeHit> results) {
    }
}
