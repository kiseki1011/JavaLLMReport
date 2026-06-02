package io.github.kiseki1011.llmreport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/** Renders findings into a GitHub-flavoured-markdown PR-comment report. */
public final class ReportRenderer {

    /** GitHub rejects comment bodies longer than this many characters. */
    public static final int GITHUB_COMMENT_LIMIT = 65_536;

    private static final int CELL_MAX = 200;
    private static final int SAFETY_MARGIN = 600;

    /**
     * @param title      report heading
     * @param marker     hidden HTML marker used by the sticky-comment step to find/update this comment
     * @param scanLabel  human label of what was scanned (e.g. "src/main/java")
     * @param repoSlug   "owner/repo" for blob links, or null
     * @param sha        commit SHA for blob links, or null
     * @param serverUrl  e.g. "https://github.com"
     * @param failOn     evaluation names that fail the build (only used to render a warning line)
     * @param sizeLimit  max characters; detail is trimmed to fit (use Integer.MAX_VALUE for the job summary)
     */
    public record Options(
            String title,
            String marker,
            String scanLabel,
            String repoSlug,
            String sha,
            String serverUrl,
            Set<String> failOn,
            int sizeLimit) {
    }

    private ReportRenderer() {
    }

    public static String render(List<Finding> findings, Options opts) {
        if (findings.isEmpty()) {
            return opts.marker() + "\n## " + opts.title() + "\n\n"
                    + "✅ `@LLMGenerated` annotations not found in " + code(opts.scanLabel()) + ".\n"
                    + footer();
        }

        String header = renderHeader(findings, opts);
        String foot = footer();
        List<String> sections = perFileSections(findings, opts);

        String fullDetail = wrapDetails(findings.size(), String.join("\n", sections), false);
        if ((long) header.length() + fullDetail.length() + foot.length() <= opts.sizeLimit()) {
            return header + fullDetail + foot;
        }

        // Too large for the target (likely a PR comment): include as many file sections as fit.
        int budget = opts.sizeLimit() - header.length() - foot.length() - SAFETY_MARGIN;
        StringBuilder kept = new StringBuilder();
        int shown = 0;
        for (String section : sections) {
            if (kept.length() + section.length() > budget) {
                break;
            }
            kept.append(section).append("\n");
            shown++;
        }
        String note = "> ⚠️ 리포트가 커서 일부만 표시했습니다. **전체 내역은 이 실행의 Job Summary**를 확인하세요. "
                + "(" + shown + "/" + sections.size() + " 파일 표시)\n\n";
        String result = header + wrapDetails(findings.size(), note + kept, true) + foot;
        if (result.length() > opts.sizeLimit()) {
            // Pathologically small limit: drop detail entirely, then hard-truncate as a last resort.
            String minimal = header + foot;
            result = minimal.length() <= opts.sizeLimit()
                    ? minimal
                    : result.substring(0, Math.max(0, opts.sizeLimit()));
        }
        return result;
    }

    // ---- header (always small / bounded) ------------------------------------------

    private static String renderHeader(List<Finding> findings, Options opts) {
        long changed = findings.stream().filter(Finding::changedInPr).count();
        StringBuilder sb = new StringBuilder();
        sb.append(opts.marker()).append("\n");
        sb.append("## ").append(opts.title()).append("\n\n");
        sb.append("Scanned **").append(findings.size()).append("** `@LLMGenerated` element")
                .append(findings.size() == 1 ? "" : "s").append(" in ").append(code(opts.scanLabel()));
        if (opts.sha() != null && !opts.sha().isBlank()) {
            sb.append(" at ").append(code(shortSha(opts.sha())));
        }
        sb.append(".");
        if (changed > 0) {
            sb.append(" 🆕 **").append(changed).append("** of them are in files changed by this PR.");
        }
        sb.append("\n\n");

        sb.append(renderEvaluationTable(findings));
        sb.append(renderInvolvementTable(findings));

        List<Finding> failing = findings.stream()
                .filter(f -> opts.failOn().contains(f.evaluation()))
                .toList();
        if (!failing.isEmpty()) {
            sb.append("> 🚨 **").append(failing.size()).append("** finding(s) match `fail-on` (")
                    .append(String.join(", ", opts.failOn())).append("); this check fails.\n\n");
        }
        return sb.toString();
    }

    private static String renderEvaluationTable(List<Finding> findings) {
        List<String> order = new ArrayList<>();
        for (Evaluation e : Evaluation.values()) {
            order.add(e.name());
        }
        Map<String, Integer> counts = tally(findings, Finding::evaluation, order);

        StringBuilder sb = new StringBuilder("### Evaluation summary\n\n");
        sb.append("|     | Evaluation | Count |\n");
        sb.append("|:---:|:-----------|------:|\n");
        int total = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String emoji = Evaluation.fromName(e.getKey()).map(Evaluation::emoji).orElse("❔");
            sb.append("| ").append(emoji).append(" | ").append(cell(e.getKey()))
                    .append(" | ").append(e.getValue()).append(" |\n");
            total += e.getValue();
        }
        sb.append("|     | **Total** | **").append(total).append("** |\n\n");
        return sb.toString();
    }

    private static String renderInvolvementTable(List<Finding> findings) {
        List<String> order = new ArrayList<>();
        for (LLMInvolvement i : LLMInvolvement.values()) {
            order.add(i.name());
        }
        Map<String, Integer> counts = tally(findings, Finding::llmInvolvement, order);

        StringBuilder sb = new StringBuilder("### LLM involvement\n\n");
        sb.append("| Involvement | Count |\n");
        sb.append("|:------------|------:|\n");
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String label = e.getKey().isBlank() ? "_(unspecified)_" : cell(e.getKey());
            sb.append("| ").append(label).append(" | ").append(e.getValue()).append(" |\n");
        }
        sb.append("\n");
        return sb.toString();
    }

    // ---- detail (per-file tables, trimmable) --------------------------------------

    private static List<String> perFileSections(List<Finding> findings, Options opts) {
        Map<String, List<Finding>> byFile = new TreeMap<>();
        for (Finding f : findings) {
            byFile.computeIfAbsent(f.file(), k -> new ArrayList<>()).add(f);
        }
        List<String> sections = new ArrayList<>();
        for (Map.Entry<String, List<Finding>> entry : byFile.entrySet()) {
            entry.getValue().sort(Comparator.comparingInt(Finding::line));
            sections.add(renderFileSection(entry.getKey(), entry.getValue(), opts));
        }
        return sections;
    }

    private static String renderFileSection(String file, List<Finding> findings, Options opts) {
        StringBuilder sb = new StringBuilder();
        sb.append("#### ").append(code(file)).append("\n\n");
        sb.append("| Evaluation | Element | Involvement | Model / Agent | Generated | Reviewed | Reason |\n");
        sb.append("|:--|:--|:--|:--|:--|:--|:--|\n");
        for (Finding f : findings) {
            sb.append("| ").append(evaluationBadge(f.evaluation()))
                    .append(" | ").append(elementCell(f, opts))
                    .append(" | ").append(blankDash(f.llmInvolvement()))
                    .append(" | ").append(modelAgentCell(f))
                    .append(" | ").append(blankDash(f.generatedAt()))
                    .append(" | ").append(reviewedCell(f))
                    .append(" | ").append(blankDash(f.evaluationReason()))
                    .append(" |\n");
        }
        sb.append("\n");
        return sb.toString();
    }

    private static String evaluationBadge(String evaluation) {
        return Evaluation.fromName(evaluation).map(Evaluation::badge).orElse("❔ " + cell(evaluation));
    }

    private static String elementCell(Finding f, Options opts) {
        String simpleType = simpleName(f.enclosingType());
        String label = switch (f.kind()) {
            case TYPE -> simpleType;
            case METHOD, CONSTRUCTOR -> simpleType + "#" + f.memberSignature();
        };
        String kindTag = "<sub>" + f.kind() + "</sub>";
        String link = link(label, f.file(), f.line(), opts);
        String badge = f.changedInPr() ? " 🆕" : "";
        return link + badge + " " + kindTag;
    }

    private static String modelAgentCell(Finding f) {
        boolean hasModel = !f.model().isBlank();
        boolean hasAgent = !f.agentName().isBlank();
        if (!hasModel && !hasAgent) {
            return "—";
        }
        if (hasModel && hasAgent) {
            return cell(f.model()) + " <sub>/ " + cell(f.agentName()) + "</sub>";
        }
        return cell(hasModel ? f.model() : f.agentName());
    }

    private static String reviewedCell(Finding f) {
        if (!f.isReviewed()) {
            return "❌";
        }
        String who = cell(f.reviewedBy());
        return f.reviewedAt().isBlank() ? "✅ " + who : "✅ " + who + " <sub>@ " + cell(f.reviewedAt()) + "</sub>";
    }

    // ---- shared helpers -----------------------------------------------------------

    private static Map<String, Integer> tally(List<Finding> findings, Function<Finding, String> key,
                                              List<String> seedOrder) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String k : seedOrder) {
            counts.put(k, 0);
        }
        for (Finding f : findings) {
            counts.merge(key.apply(f), 1, Integer::sum);
        }
        return counts;
    }

    private static String wrapDetails(int count, String inner, boolean partial) {
        String label = partial ? "Detailed findings (partial)" : "Detailed findings (" + count + ")";
        // The blank line after </summary> is required for the tables inside to render.
        return "<details>\n<summary><strong>" + label + "</strong> — click to expand</summary>\n\n"
                + inner + "\n</details>\n";
    }

    private static String link(String label, String file, int line, Options opts) {
        String text = cell(label) + " :" + line;
        if (opts.repoSlug() == null || opts.repoSlug().isBlank()
                || opts.sha() == null || opts.sha().isBlank()) {
            return text;
        }
        String url = opts.serverUrl() + "/" + opts.repoSlug() + "/blob/" + opts.sha() + "/" + file + "#L" + line;
        return "[" + text + "](" + url + ")";
    }

    /**
     * Escape a value for safe inclusion in a single GFM table cell.
     *
     * <p>Order matters: HTML entities and angle brackets are escaped first, and only
     * then are real newlines turned into literal {@code <br>} tags — otherwise the
     * just-inserted {@code <br>} would itself be escaped into {@code &lt;br&gt;}.
     */
    private static String cell(String raw) {
        if (raw == null || raw.isBlank()) {
            return "—";
        }
        String t = raw;
        if (t.length() > CELL_MAX) {
            t = t.substring(0, CELL_MAX) + "…";
        }
        return t.replace("&", "&amp;")
                .replace("\\", "\\\\")
                .replace("|", "&#124;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .replace("\n", "<br>");
    }

    private static String blankDash(String raw) {
        return (raw == null || raw.isBlank()) ? "—" : cell(raw);
    }

    private static String code(String s) {
        return "`" + (s == null ? "" : s) + "`";
    }

    private static String simpleName(String fqn) {
        if (fqn == null) {
            return "";
        }
        int dot = fqn.lastIndexOf('.');
        return dot >= 0 ? fqn.substring(dot + 1) : fqn;
    }

    private static String shortSha(String sha) {
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
    }

    private static String footer() {
        return "\n<sub>Generated by "
                + "[JavaLLMReport](https://github.com/kiseki1011/JavaLLMReport)"
                + " · re-runs update this comment in place.</sub>\n";
    }
}
