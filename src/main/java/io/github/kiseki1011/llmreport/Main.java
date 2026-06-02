package io.github.kiseki1011.llmreport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * CLI entry point. Scans source for {@code @LLMGenerated}, writes a markdown report,
 * optionally appends it to the GitHub job summary, exposes action outputs, and exits
 * non-zero when findings match {@code --fail-on}.
 *
 * <p>Posting the report to the PR is intentionally NOT this tool's job — a separate,
 * well-tested workflow step (e.g. a sticky-comment action) reads the markdown file.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        Args a;
        try {
            a = Args.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println("[llm-report] " + e.getMessage());
            System.err.println(Args.usage());
            System.exit(64); // EX_USAGE
            return;
        }
        if (a.help) {
            System.out.println(Args.usage());
            return;
        }

        try {
            run(a);
        } catch (Exception e) {
            System.err.println("[llm-report] fatal: " + e.getMessage());
            System.exit(70); // EX_SOFTWARE
        }
    }

    private static void run(Args a) throws IOException {
        Path repoRoot = a.repoRoot.toAbsolutePath().normalize();
        Set<String> changed = readChangedFiles(a.changedFiles, repoRoot);

        List<Finding> findings =
                LLMGeneratedScanner.scan(a.scanPaths, repoRoot, a.includeTests, changed);

        String scanLabel = a.scanPaths.stream().map(Path::toString).distinct().collect(Collectors.joining(", "));

        ReportRenderer.Options commentOpts = new ReportRenderer.Options(
                a.title, a.marker, scanLabel, a.repo, a.sha, a.serverUrl, a.failOn,
                ReportRenderer.GITHUB_COMMENT_LIMIT - 1_000); // headroom under the hard cap
        ReportRenderer.Options summaryOpts = new ReportRenderer.Options(
                a.title, a.marker, scanLabel, a.repo, a.sha, a.serverUrl, a.failOn, Integer.MAX_VALUE);

        String comment = ReportRenderer.render(findings, commentOpts);
        String full = ReportRenderer.render(findings, summaryOpts);

        // 1) report file consumed by the sticky-comment step
        Path reportOut = repoRoot.resolve(a.reportOut);
        if (reportOut.getParent() != null) {
            Files.createDirectories(reportOut.getParent());
        }
        Files.writeString(reportOut, comment, StandardCharsets.UTF_8);

        // 2) full report into the run's Job Summary (much larger budget than a comment)
        if (a.stepSummary != null) {
            appendFile(a.stepSummary, full + "\n");
        }

        // 3) action outputs
        Tally tally = Tally.of(findings, a.failOn);
        if (a.githubOutput != null) {
            StringBuilder out = new StringBuilder();
            out.append("report-path=").append(reportOut).append("\n");
            out.append("total-count=").append(tally.total).append("\n");
            out.append("problem-count=").append(tally.problem).append("\n");
            out.append("security-count=").append(tally.security).append("\n");
            out.append("not-reviewed-count=").append(tally.notReviewed).append("\n");
            out.append("failing-count=").append(tally.failing).append("\n");
            appendFile(a.githubOutput, out.toString());
        }

        // 4) human-readable CI log line
        System.out.printf("[llm-report] total=%d problem=%d security=%d not-reviewed=%d failing=%d -> %s%n",
                tally.total, tally.problem, tally.security, tally.notReviewed, tally.failing, reportOut);

        // 5) fail the build if requested
        if (!a.failOn.isEmpty() && tally.failing > 0) {
            System.err.printf("[llm-report] failing: %d finding(s) match fail-on %s%n", tally.failing, a.failOn);
            System.exit(1);
        }
    }

    private static Set<String> readChangedFiles(Path file, Path repoRoot) throws IOException {
        if (file == null) {
            return Set.of();
        }
        Path resolved = repoRoot.resolve(file);
        if (!Files.exists(resolved)) {
            System.err.println("[llm-report] changed-files list not found, ignoring: " + resolved);
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String line : Files.readAllLines(resolved, StandardCharsets.UTF_8)) {
            String p = line.trim().replace('\\', '/');
            if (!p.isEmpty()) {
                set.add(p);
            }
        }
        return set;
    }

    private static void appendFile(Path file, String content) throws IOException {
        Files.writeString(file, content, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** Aggregate counts derived from findings. */
    private record Tally(int total, int problem, int security, int notReviewed, int failing) {
        static Tally of(List<Finding> findings, Set<String> failOn) {
            int problem = 0;
            int security = 0;
            int notReviewed = 0;
            int failing = 0;
            for (Finding f : findings) {
                if (Evaluation.fromName(f.evaluation()).map(Evaluation::isProblem).orElse(false)) {
                    problem++;
                }
                if (Evaluation.SECURITY_PROBLEM.name().equals(f.evaluation())) {
                    security++;
                }
                if (Evaluation.NOT_REVIEWED.name().equals(f.evaluation())) {
                    notReviewed++;
                }
                if (failOn.contains(f.evaluation())) {
                    failing++;
                }
            }
            return new Tally(findings.size(), problem, security, notReviewed, failing);
        }
    }

    /** Parsed command-line arguments. */
    private static final class Args {
        List<Path> scanPaths = new ArrayList<>();
        Path repoRoot = Paths.get("");
        Path reportOut = Paths.get("llm-report.md");
        Path githubOutput = envPath("GITHUB_OUTPUT");
        Path stepSummary = envPath("GITHUB_STEP_SUMMARY");
        Path changedFiles = null;
        Set<String> failOn = new LinkedHashSet<>();
        boolean includeTests = false;
        String repo = System.getenv("GITHUB_REPOSITORY");
        String sha = System.getenv("GITHUB_SHA");
        String serverUrl = orDefault(System.getenv("GITHUB_SERVER_URL"), "https://github.com");
        String title = "🤖 LLM-Generated Code Report";
        String marker = "<!-- llm-report -->";
        boolean help = false;

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                String arg = argv[i];
                switch (arg) {
                    case "--help", "-h" -> a.help = true;
                    case "--include-tests" -> a.includeTests = true;
                    case "--scan-path" -> a.scanPaths.add(Paths.get(value(argv, ++i, arg)));
                    case "--repo-root" -> a.repoRoot = Paths.get(value(argv, ++i, arg));
                    case "--report-out" -> a.reportOut = Paths.get(value(argv, ++i, arg));
                    case "--github-output" -> a.githubOutput = Paths.get(value(argv, ++i, arg));
                    case "--step-summary" -> a.stepSummary = Paths.get(value(argv, ++i, arg));
                    case "--changed-files" -> a.changedFiles = Paths.get(value(argv, ++i, arg));
                    case "--fail-on" -> a.failOn = parseFailOn(value(argv, ++i, arg));
                    case "--repo" -> a.repo = value(argv, ++i, arg);
                    case "--sha" -> a.sha = value(argv, ++i, arg);
                    case "--server-url" -> a.serverUrl = value(argv, ++i, arg);
                    case "--title" -> a.title = value(argv, ++i, arg);
                    case "--marker" -> a.marker = value(argv, ++i, arg);
                    default -> throw new IllegalArgumentException("unknown argument: " + arg);
                }
            }
            if (a.scanPaths.isEmpty()) {
                a.scanPaths.add(Paths.get(".")); // whole repo by default
            }
            return a;
        }

        private static Set<String> parseFailOn(String csv) {
            Set<String> set = new LinkedHashSet<>();
            for (String part : csv.split(",")) {
                String v = part.trim().toUpperCase();
                if (!v.isEmpty() && !v.equals("NONE")) {
                    set.add(v);
                }
            }
            return set;
        }

        private static String value(String[] argv, int i, String flag) {
            if (i >= argv.length) {
                throw new IllegalArgumentException("missing value for " + flag);
            }
            return argv[i];
        }

        private static Path envPath(String name) {
            String v = System.getenv(name);
            return (v == null || v.isBlank()) ? null : Paths.get(v);
        }

        private static String orDefault(String v, String def) {
            return (v == null || v.isBlank()) ? def : v;
        }

        static String usage() {
            return String.join("\n",
                    "Usage: java -jar scanner-all.jar [options]",
                    "  --scan-path <dir>      directory to scan (repeatable; default '.')",
                    "  --repo-root <dir>      repository root for relative paths (default: cwd)",
                    "  --report-out <file>    markdown report output (default: llm-report.md)",
                    "  --changed-files <file> newline-separated changed paths (PR 'new' badge)",
                    "  --fail-on <CSV>        evaluations that fail the build, e.g. SECURITY_PROBLEM",
                    "  --include-tests        also scan src/test/ sources",
                    "  --repo <owner/repo>    for blob links (default: $GITHUB_REPOSITORY)",
                    "  --sha <sha>            for blob links (default: $GITHUB_SHA)",
                    "  --server-url <url>     (default: $GITHUB_SERVER_URL or https://github.com)",
                    "  --title <text>         report heading",
                    "  --marker <text>        hidden sticky-comment marker",
                    "  --github-output <file> action outputs (default: $GITHUB_OUTPUT)",
                    "  --step-summary <file>  job summary (default: $GITHUB_STEP_SUMMARY)",
                    "  -h, --help");
        }
    }
}
