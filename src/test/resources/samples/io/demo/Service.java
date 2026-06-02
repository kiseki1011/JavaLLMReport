package io.demo;

import io.demo.ann.Evaluation;
import io.demo.ann.LLMGenerated;
import io.demo.ann.LLMInvolvement;

@LLMGenerated(
        llmInvolvement = LLMInvolvement.ASSISTED,
        evaluation = Evaluation.APPROVED,
        evaluationReason = "Reviewed and approved",
        model = "claude-opus-4",
        agentName = "claude-code",
        generatedAt = "2026-06-01",
        reviewedBy = "alice",
        reviewedAt = "2026-06-02")
public class Service {

    // evaluation omitted -> must default to NOT_REVIEWED
    @LLMGenerated(llmInvolvement = LLMInvolvement.ASSISTED)
    public Service() {
    }

    // pipe and newline in the reason exercise table-cell escaping
    @LLMGenerated(
            llmInvolvement = LLMInvolvement.VIBE_CODED,
            evaluation = Evaluation.SECURITY_PROBLEM,
            evaluationReason = "Builds SQL via string concat | injection risk\nUse a parameterized query")
    public String query(String userInput) {
        return "SELECT * FROM t WHERE x = '" + userInput + "'";
    }

    // marker annotation -> all members default; involvement unspecified
    @LLMGenerated
    void helper() {
    }

    @LLMGenerated(llmInvolvement = LLMInvolvement.ASSISTED, evaluation = Evaluation.NEEDS_REFACTOR)
    static class Inner {
    }
}
