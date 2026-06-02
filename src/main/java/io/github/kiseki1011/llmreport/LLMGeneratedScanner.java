package io.github.kiseki1011.llmreport;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.visitor.VoidVisitorAdapter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Stream;

/**
 * Walks a source tree and collects every {@code @LLMGenerated} usage by parsing each
 * {@code .java} file into an AST with JavaParser.
 *
 * <p>This is mandatory rather than a choice: {@code @LLMGenerated} is
 * {@code @Retention(SOURCE)}, so it is erased by the compiler and is invisible to
 * reflection and to compiled {@code .class} files. Source parsing needs neither a
 * successful compile nor the project's classpath.
 */
public final class LLMGeneratedScanner {

    /** Simple name of the annotation we look for. */
    static final String TARGET = "LLMGenerated";

    /** Directory names skipped entirely (build output, VCS, IDE, deps, generated code). */
    private static final Set<String> EXCLUDED_DIRS = Set.of(
            "build", "target", "out", "bin", ".gradle", ".git", ".idea",
            ".settings", "node_modules", ".mvn", "generated", "generated-sources");

    private LLMGeneratedScanner() {
    }

    /**
     * @param roots        directories (or files) to scan; resolved against {@code repoRoot}
     * @param repoRoot     absolute repository root used to compute relative paths
     * @param includeTests when false, paths under {@code src/test/} are skipped
     * @param changedFiles repo-relative paths changed by the PR (for the "new in PR" badge); may be empty
     */
    public static List<Finding> scan(List<Path> roots, Path repoRoot, boolean includeTests,
                                     Set<String> changedFiles) {
        ParserConfiguration config = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE);
        JavaParser parser = new JavaParser(config);

        List<Finding> findings = new ArrayList<>();
        for (Path abs : effectiveRoots(roots, repoRoot)) {
            if (!Files.exists(abs)) {
                System.err.println("[llm-report] scan path does not exist, skipping: " + abs);
                continue;
            }
            scanRoot(parser, abs, repoRoot, includeTests, changedFiles, findings);
        }
        return findings;
    }

    /**
     * Normalize roots and drop any root nested under (or equal to) another, so overlapping
     * scan paths (e.g. "." and "src/main/java") never parse the same file twice and double-count.
     */
    private static List<Path> effectiveRoots(List<Path> roots, Path repoRoot) {
        List<Path> normalized = roots.stream()
                .map(r -> repoRoot.resolve(r).normalize())
                .distinct()
                .toList();
        List<Path> effective = new ArrayList<>();
        for (Path candidate : normalized) {
            boolean coveredByAncestor = normalized.stream()
                    .anyMatch(other -> !other.equals(candidate) && candidate.startsWith(other));
            if (!coveredByAncestor) {
                effective.add(candidate);
            }
        }
        return effective;
    }

    private static void scanRoot(JavaParser parser, Path root, Path repoRoot, boolean includeTests,
                                 Set<String> changedFiles, List<Finding> findings) {
        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".java"))
                    .forEach(p -> {
                        String rel = relativize(repoRoot, p);
                        if (isExcluded(rel) || (!includeTests && isTest(rel))) {
                            return;
                        }
                        parseFile(parser, p, rel, changedFiles.contains(rel), findings);
                    });
        } catch (IOException e) {
            throw new UncheckedIOException("Failed walking " + root, e);
        }
    }

    private static void parseFile(JavaParser parser, Path file, String rel, boolean changedInPr,
                                  List<Finding> findings) {
        try {
            ParseResult<CompilationUnit> result = parser.parse(file);
            Optional<CompilationUnit> cu = result.getResult();
            if (cu.isPresent()) {
                cu.get().accept(new Visitor(rel, changedInPr), findings);
            } else {
                System.err.println("[llm-report] could not parse (skipped): " + rel);
            }
        } catch (Exception e) {
            // Never let one malformed file abort the whole scan.
            System.err.println("[llm-report] error parsing " + rel + ": " + e.getMessage());
        }
    }

    private static String relativize(Path repoRoot, Path file) {
        Path rel = repoRoot.relativize(file.toAbsolutePath().normalize());
        return rel.toString().replace('\\', '/');
    }

    private static boolean isExcluded(String rel) {
        for (String seg : rel.split("/")) {
            if (EXCLUDED_DIRS.contains(seg)) {   // whole-segment match: don't drop e.g. "generatedreports"
                return true;
            }
        }
        return false;
    }

    /** True for Maven/Gradle test sources: adjacent {@code src/test/} path segments. */
    private static boolean isTest(String rel) {
        String[] segs = rel.split("/");
        for (int i = 0; i + 1 < segs.length; i++) {
            if (segs[i].equals("src") && segs[i + 1].equals("test")) {
                return true;
            }
        }
        return false;
    }

    /** Collects findings for one compilation unit. */
    private static final class Visitor extends VoidVisitorAdapter<List<Finding>> {
        private final String file;
        private final boolean changedInPr;

        Visitor(String file, boolean changedInPr) {
            this.file = file;
            this.changedInPr = changedInPr;
        }

        // @Target(TYPE) covers class/interface, enum, record and annotation types.
        @Override
        public void visit(ClassOrInterfaceDeclaration n, List<Finding> out) {
            collectType(n, out);
            super.visit(n, out);
        }

        @Override
        public void visit(EnumDeclaration n, List<Finding> out) {
            collectType(n, out);
            super.visit(n, out);
        }

        @Override
        public void visit(RecordDeclaration n, List<Finding> out) {
            collectType(n, out);
            super.visit(n, out);
        }

        @Override
        public void visit(AnnotationDeclaration n, List<Finding> out) {
            collectType(n, out);
            super.visit(n, out);
        }

        @Override
        public void visit(MethodDeclaration n, List<Finding> out) {
            collect(n.getAnnotations(), ElementKind.METHOD, enclosingType(n),
                    signature(n.getNameAsString(), n.getParameters()), out);
            super.visit(n, out);
        }

        @Override
        public void visit(ConstructorDeclaration n, List<Finding> out) {
            collect(n.getAnnotations(), ElementKind.CONSTRUCTOR, enclosingType(n),
                    signature(n.getNameAsString(), n.getParameters()), out);
            super.visit(n, out);
        }

        // record compact constructors are a distinct node type, not ConstructorDeclaration.
        @Override
        public void visit(CompactConstructorDeclaration n, List<Finding> out) {
            collect(n.getAnnotations(), ElementKind.CONSTRUCTOR, enclosingType(n),
                    n.getNameAsString() + "()", out);
            super.visit(n, out);
        }

        private void collectType(TypeDeclaration<?> n, List<Finding> out) {
            collect(n.getAnnotations(), ElementKind.TYPE, dotted(n), "", out);
        }

        private void collect(List<AnnotationExpr> annotations, ElementKind kind,
                             String enclosing, String memberSig, List<Finding> out) {
            for (AnnotationExpr a : annotations) {
                if (isTarget(a)) {
                    out.add(toFinding(a, kind, enclosing, memberSig));
                }
            }
        }

        private Finding toFinding(AnnotationExpr a, ElementKind kind, String enclosing, String memberSig) {
            Map<String, Expression> m = memberMap(a);
            int line = a.getBegin().map(p -> p.line).orElse(-1);
            return new Finding(
                    file, line, kind, enclosing, memberSig,
                    enumValue(m.get("llmInvolvement"), ""),                  // required member, no declared default
                    enumValue(m.get("evaluation"), Evaluation.DEFAULT_NAME), // omitted -> NOT_REVIEWED
                    stringValue(m.get("evaluationReason"), ""),
                    stringValue(m.get("generatedAt"), ""),
                    stringValue(m.get("model"), ""),
                    stringValue(m.get("agentName"), ""),
                    stringValue(m.get("reviewedBy"), ""),
                    stringValue(m.get("reviewedAt"), ""),
                    changedInPr);
        }
    }

    // ---- annotation reading helpers -------------------------------------------------

    private static boolean isTarget(AnnotationExpr a) {
        String name = a.getNameAsString();           // exactly as written (may be qualified)
        return name.equals(TARGET) || name.endsWith("." + TARGET);
    }

    /** Normalize the three annotation shapes into a member-name -> value-expression map. */
    private static Map<String, Expression> memberMap(AnnotationExpr a) {
        Map<String, Expression> map = new LinkedHashMap<>();
        if (a instanceof NormalAnnotationExpr na) {
            for (MemberValuePair pair : na.getPairs()) {
                map.put(pair.getNameAsString(), pair.getValue());
            }
        } else if (a instanceof SingleMemberAnnotationExpr sa) {
            map.put("value", sa.getMemberValue());
        }
        // MarkerAnnotationExpr -> empty map -> all members fall back to defaults.
        return map;
    }

    /** Read an enum constant's simple name; falls back to {@code def} when omitted. */
    private static String enumValue(Expression e, String def) {
        if (e == null) {
            return def;                                  // JavaParser does NOT synthesize defaults
        }
        if (e instanceof FieldAccessExpr fa) {
            return fa.getNameAsString();                 // Evaluation.APPROVED -> APPROVED
        }
        if (e instanceof NameExpr ne) {
            return ne.getNameAsString();                 // static-imported APPROVED
        }
        return e.toString();
    }

    /** Read a String literal's value (decoded, no quotes); falls back to {@code def}. */
    private static String stringValue(Expression e, String def) {
        if (e == null) {
            return def;
        }
        if (e instanceof StringLiteralExpr s) {
            return s.asString();                         // asString(), not toString()
        }
        return e.toString();
    }

    private static String signature(String name, NodeList<Parameter> params) {
        StringJoiner joiner = new StringJoiner(", ", name + "(", ")");
        params.forEach(p -> joiner.add(p.getType().asString()));
        return joiner.toString();
    }

    private static String dotted(TypeDeclaration<?> t) {
        return t.getFullyQualifiedName().orElse(t.getNameAsString());
    }

    private static String enclosingType(Node member) {
        for (Optional<Node> cur = member.getParentNode(); cur.isPresent(); cur = cur.get().getParentNode()) {
            if (cur.get() instanceof TypeDeclaration<?> td) {
                return dotted(td);
            }
        }
        return "<unknown>";
    }
}
