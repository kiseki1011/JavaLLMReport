package io.demo;

import io.demo.ann.LLMGenerated;
import io.demo.ann.LLMInvolvement;

import static io.demo.ann.Evaluation.PERFORMANCE_PROBLEM;

// enum value via static import -> parses as NameExpr (not FieldAccessExpr)
@LLMGenerated(llmInvolvement = LLMInvolvement.VIBE_CODED, evaluation = PERFORMANCE_PROBLEM)
public record Point(int x, int y) {

    // compact constructor is a distinct AST node (CompactConstructorDeclaration)
    @LLMGenerated(llmInvolvement = LLMInvolvement.ASSISTED, evaluation = io.demo.ann.Evaluation.ACCEPTABLE)
    public Point {
    }
}
