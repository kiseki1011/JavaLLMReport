package io.github.kiseki1011.llmreport;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class ReportRendererTest {

    private static List<Finding> scanSamples(Set<String> changed) throws Exception {
        URL url = ReportRendererTest.class.getClassLoader().getResource("samples");
        Path samples = Paths.get(url.toURI());
        return LLMGeneratedScanner.scan(List.of(Paths.get(".")), samples, true, changed);
    }

    private static ReportRenderer.Options opts(int limit) {
        return new ReportRenderer.Options(
                "🤖 LLM-Generated Code Report",
                "<!-- llm-report -->",
                "src/test/resources/samples",
                "kiseki1011/JavaLLMReport",
                "abc1234def5678",
                "https://github.com",
                Set.of("SECURITY_PROBLEM"),
                limit);
    }

    @Test
    void rendersMarkerHeaderAndSummaryTables() throws Exception {
        String md = ReportRenderer.render(scanSamples(Set.of()), opts(Integer.MAX_VALUE));

        assertTrue(md.startsWith("<!-- llm-report -->"), "must begin with sticky marker");
        assertTrue(md.contains("### Evaluation summary"));
        assertTrue(md.contains("| 🔴 | SECURITY_PROBLEM | 1 |"), "security row with count");
        assertTrue(md.contains("| 🟢 | APPROVED | 2 |"), "approved row with count");
        assertTrue(md.contains("**Total** | **8**"), "total row");
        assertTrue(md.contains("### LLM involvement"));
        assertTrue(md.contains("| ASSISTED | 5 |"));
        assertTrue(md.contains("| VIBE_CODED | 2 |"));
        assertTrue(md.contains("_(unspecified)_ | 1 |"), "bare-marker involvement bucket");
    }

    @Test
    void escapesPipesAndNewlinesInReason() throws Exception {
        String md = ReportRenderer.render(scanSamples(Set.of()), opts(Integer.MAX_VALUE));
        assertTrue(md.contains("&#124;"), "pipe must be HTML-escaped inside a cell");
        assertTrue(md.contains("injection risk<br>Use a parameterized query"), "newline becomes <br>");
        assertFalse(md.contains("injection risk | "), "raw pipe must not leak into a cell");
    }

    @Test
    void rendersDetailsBlockAndBlobLinks() throws Exception {
        String md = ReportRenderer.render(scanSamples(Set.of()), opts(Integer.MAX_VALUE));
        assertTrue(md.contains("<details>"), "detail collapsible present");
        assertTrue(md.contains(
                "https://github.com/kiseki1011/JavaLLMReport/blob/abc1234def5678/io/demo/Service.java#L"),
                "blob link to file+line");
    }

    @Test
    void rendersFailOnWarningWhenMatched() throws Exception {
        String md = ReportRenderer.render(scanSamples(Set.of()), opts(Integer.MAX_VALUE));
        assertTrue(md.contains("🚨"), "fail-on warning present (SECURITY_PROBLEM matched)");
    }

    @Test
    void marksChangedFindingsWithBadge() throws Exception {
        String md = ReportRenderer.render(scanSamples(Set.of("io/demo/Service.java")), opts(Integer.MAX_VALUE));
        assertTrue(md.contains("🆕"), "changed-in-PR badge present");
    }

    @Test
    void emptyFindingsRenderCleanMessage() {
        String md = ReportRenderer.render(List.of(), opts(Integer.MAX_VALUE));
        assertTrue(md.startsWith("<!-- llm-report -->"));
        assertTrue(md.contains("not found"));
    }

    @Test
    void trimsDetailWhenOverSizeLimit() throws Exception {
        List<Finding> findings = scanSamples(Set.of());
        String full = ReportRenderer.render(findings, opts(Integer.MAX_VALUE));
        int limit = full.length() - 1; // force the trimming branch
        String trimmed = ReportRenderer.render(findings, opts(limit));
        assertTrue(trimmed.length() <= limit, "trimmed output stays under the limit");
        assertTrue(trimmed.contains("Job Summary"), "explains where the full report is");
    }
}
