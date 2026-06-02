package io.github.kiseki1011.llmreport;

import java.util.Optional;


public enum Evaluation {
    SECURITY_PROBLEM("🔴", true),     // 🔴
    PERFORMANCE_PROBLEM("🟠", true),  // 🟠
    NEEDS_REFACTOR("🟡", true),       // 🟡
    ACCEPTABLE("🔵", false),          // 🔵
    APPROVED("🟢", false),            // 🟢
    NOT_REVIEWED("⚪", false);        // ⚪

    /** Default applied when the {@code evaluation} member is omitted in source. */
    public static final String DEFAULT_NAME = NOT_REVIEWED.name();

    private final String emoji;
    private final boolean problem;

    Evaluation(String emoji, boolean problem) {
        this.emoji = emoji;
        this.problem = problem;
    }

    public String emoji() {
        return emoji;
    }

    /** Whether this evaluation represents a problem worth surfacing in counts. */
    public boolean isProblem() {
        return problem;
    }

    /** {@code "🔴 SECURITY_PROBLEM"} */
    public String badge() {
        return emoji + " " + name();
    }

    public static Optional<Evaluation> fromName(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        for (Evaluation e : values()) {
            if (e.name().equals(raw)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }
}
