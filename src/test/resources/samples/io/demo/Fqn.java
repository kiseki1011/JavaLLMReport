package io.demo;

public class Fqn {

    // fully-qualified annotation usage -> matched via endsWith(".LLMGenerated")
    @io.demo.ann.LLMGenerated(
            llmInvolvement = io.demo.ann.LLMInvolvement.ASSISTED,
            evaluation = io.demo.ann.Evaluation.APPROVED)
    public void m() {
    }
}
