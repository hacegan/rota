package dev.rota.knowledge;

import dev.rota.application.PolicyDocument;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P24: the policy corpus is read from the repository's fixtures/policies (found upwards). */
class PolicyFilesTest {

    @Test
    void parsesTitleAndBody() {
        PolicyDocument doc = PolicyFiles.parse("overtime", "# Overtime policy\r\n\r\nPaid at 150 percent.\n");
        assertEquals("overtime", doc.id());
        assertEquals("Overtime policy", doc.title());
        assertEquals("Paid at 150 percent.", doc.text());
        assertEquals("plain", PolicyFiles.parse("plain", "No heading.").title());
    }

    @Test
    void readsTheRepositoryCorpus() {
        List<PolicyDocument> docs = new PolicyFiles(PolicyFiles.locate("")).documents();
        assertTrue(docs.size() >= 10, "policy documents: " + docs.size());
        assertTrue(docs.stream().anyMatch(d -> d.id().equals("overtime") && d.title().equals("Overtime policy")));
        assertFalse(docs.stream().anyMatch(d -> d.text().isBlank()));
        assertEquals(docs.stream().map(PolicyDocument::id).sorted().toList(), docs.stream().map(PolicyDocument::id).toList());
    }
}
