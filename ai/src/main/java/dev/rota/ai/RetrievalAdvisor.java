package dev.rota.ai;

import dev.rota.application.KnowledgeHit;
import dev.rota.application.SearchKnowledge;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.Ordered;

import java.util.ArrayList;
import java.util.List;

/**
 * Retrieval over the P24 knowledge store (SearchKnowledge): adds the top policy chunks for the request's
 * query as a context message. Runs before {@link GuardrailAdvisor}, so retrieved text is scanned too.
 */
public final class RetrievalAdvisor implements CallAdvisor {

    public static final String QUERY = "rota.ai.query";
    static final int TOP_K = 3;

    private final SearchKnowledge search;

    public RetrievalAdvisor(SearchKnowledge search) {
        this.search = search;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        Object value = request.context().get(QUERY);
        if (value == null || value.toString().isBlank()) {
            return chain.nextCall(request);
        }
        String query = value.toString().strip();
        if (query.length() > SearchKnowledge.MAX_QUERY_CHARS) {
            query = query.substring(0, SearchKnowledge.MAX_QUERY_CHARS);
        }
        StringBuilder context = new StringBuilder("Policy excerpts (cite documentId and quote the exact text):");
        for (KnowledgeHit hit : search.search(query, TOP_K)) {
            context.append("\n[").append(hit.documentId()).append("] ").append(hit.title()).append(": ").append(hit.text());
        }
        List<Message> messages = new ArrayList<>(request.prompt().getInstructions());
        messages.add(Prompts.context(context.toString()));
        return chain.nextCall(request.mutate().prompt(new Prompt(messages, request.prompt().getOptions())).build());
    }

    @Override
    public String getName() {
        return "rota-retrieval";
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2000;
    }
}
