package io.github.kiseki1011.llmreport;

/**
 * One {@code @LLMGenerated} usage discovered in source.
 *
 * <p>{@code evaluation} and {@code llmInvolvement} are kept as raw constant-name
 * strings (not enums) so the tool tolerates anything the source contains and applies
 * the annotation's declared defaults itself (an omitted {@code evaluation} becomes
 * {@code NOT_REVIEWED}).
 *
 * @param file           repo-relative path, forward slashes (e.g. {@code src/main/java/x/Foo.java})
 * @param line           1-based line of the annotation
 * @param kind           TYPE / METHOD / CONSTRUCTOR
 * @param enclosingType  fully-qualified (or simple) name of the enclosing type
 * @param memberSignature method/constructor signature, or "" for a type
 * @param changedInPr    true if this file is in the PR's changed-file set
 */
public record Finding(
        String file,
        int line,
        ElementKind kind,
        String enclosingType,
        String memberSignature,
        String llmInvolvement,
        String evaluation,
        String evaluationReason,
        String generatedAt,
        String model,
        String agentName,
        String reviewedBy,
        String reviewedAt,
        boolean changedInPr) {

    /** A reviewer was recorded. */
    public boolean isReviewed() {
        return reviewedBy != null && !reviewedBy.isBlank();
    }

    /** Display label for the annotated element, e.g. {@code com.demo.Foo#bar(int)}. */
    public String elementLabel() {
        return switch (kind) {
            case TYPE -> enclosingType;
            case METHOD, CONSTRUCTOR -> enclosingType + "#" + memberSignature;
        };
    }
}
