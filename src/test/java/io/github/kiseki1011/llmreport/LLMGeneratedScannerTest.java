package io.github.kiseki1011.llmreport;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class LLMGeneratedScannerTest {

    private static Path samplesRoot() throws Exception {
        URL url = LLMGeneratedScannerTest.class.getClassLoader().getResource("samples");
        assertNotNull(url, "src/test/resources/samples must be on the test classpath");
        return Paths.get(url.toURI());
    }

    private static List<Finding> scan(Set<String> changed) throws Exception {
        return LLMGeneratedScanner.scan(List.of(Paths.get(".")), samplesRoot(), true, changed);
    }

    private static Finding one(List<Finding> findings, ElementKind kind, String sigOrType) {
        return findings.stream()
                .filter(f -> f.kind() == kind)
                .filter(f -> f.memberSignature().equals(sigOrType)
                        || f.enclosingType().endsWith(sigOrType))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no finding for " + kind + " " + sigOrType));
    }

    @Test
    void findsExpectedTotal() throws Exception {
        assertEquals(8, scan(Set.of()).size());
    }

    @Test
    void countsPerEvaluationApplyDefaults() throws Exception {
        Map<String, Long> byEval = scan(Set.of()).stream()
                .collect(groupingBy(Finding::evaluation, counting()));
        assertEquals(2L, byEval.get("APPROVED"));
        assertEquals(1L, byEval.get("ACCEPTABLE"));
        assertEquals(1L, byEval.get("NEEDS_REFACTOR"));
        assertEquals(1L, byEval.get("PERFORMANCE_PROBLEM"));
        assertEquals(1L, byEval.get("SECURITY_PROBLEM"));
        // constructor with omitted evaluation + marker helper both default to NOT_REVIEWED
        assertEquals(2L, byEval.get("NOT_REVIEWED"));
    }

    @Test
    void countsPerElementKind() throws Exception {
        Map<ElementKind, Long> byKind = scan(Set.of()).stream()
                .collect(groupingBy(Finding::kind, counting()));
        assertEquals(3L, byKind.get(ElementKind.TYPE));        // Service, Inner, Point
        assertEquals(3L, byKind.get(ElementKind.METHOD));      // query, helper, Fqn#m
        assertEquals(2L, byKind.get(ElementKind.CONSTRUCTOR)); // Service(), Point compact
    }

    @Test
    void countsPerInvolvement() throws Exception {
        Map<String, Long> byInv = scan(Set.of()).stream()
                .collect(groupingBy(Finding::llmInvolvement, counting()));
        assertEquals(5L, byInv.get("ASSISTED"));
        assertEquals(2L, byInv.get("VIBE_CODED"));
        assertEquals(1L, byInv.get(""));   // bare marker -> required member absent
    }

    @Test
    void omittedEvaluationDefaultsToNotReviewed() throws Exception {
        Finding ctor = one(scan(Set.of()), ElementKind.CONSTRUCTOR, "Service()");
        assertEquals("NOT_REVIEWED", ctor.evaluation());
        assertEquals("ASSISTED", ctor.llmInvolvement());
    }

    @Test
    void markerAnnotationHasAllDefaults() throws Exception {
        Finding helper = one(scan(Set.of()), ElementKind.METHOD, "helper()");
        assertEquals("NOT_REVIEWED", helper.evaluation());
        assertEquals("", helper.llmInvolvement());
        assertEquals("", helper.model());
    }

    @Test
    void staticImportedEnumConstantIsRead() throws Exception {
        Finding point = one(scan(Set.of()), ElementKind.TYPE, "io.demo.Point");
        assertEquals("PERFORMANCE_PROBLEM", point.evaluation());
        assertEquals("VIBE_CODED", point.llmInvolvement());
    }

    @Test
    void recordCompactConstructorIsDetected() throws Exception {
        Finding compact = one(scan(Set.of()), ElementKind.CONSTRUCTOR, "Point()");
        assertEquals("ACCEPTABLE", compact.evaluation());
        assertTrue(compact.enclosingType().endsWith("Point"));
    }

    @Test
    void fullyQualifiedAnnotationIsMatched() throws Exception {
        Finding m = one(scan(Set.of()), ElementKind.METHOD, "m()");
        assertEquals("APPROVED", m.evaluation());
    }

    @Test
    void stringMembersAreDecodedWithRawPipeAndNewline() throws Exception {
        Finding query = one(scan(Set.of()), ElementKind.METHOD, "query(String)");
        assertEquals("SECURITY_PROBLEM", query.evaluation());
        assertTrue(query.evaluationReason().contains("|"), "raw pipe preserved before rendering");
        assertTrue(query.evaluationReason().contains("\n"), "raw newline preserved before rendering");
    }

    @Test
    void changedFilesAreFlagged() throws Exception {
        List<Finding> findings = scan(Set.of("io/demo/Service.java"));
        assertTrue(findings.stream()
                        .filter(f -> f.file().equals("io/demo/Service.java"))
                        .allMatch(Finding::changedInPr),
                "Service.java findings should be flagged as changed");
        assertFalse(findings.stream()
                        .filter(f -> f.file().equals("io/demo/Point.java"))
                        .anyMatch(Finding::changedInPr),
                "Point.java findings should not be flagged");
    }

    @Test
    void overlappingScanPathsDoNotDoubleCount() throws Exception {
        // "." plus a nested subdir must not parse the same files twice.
        List<Finding> findings = LLMGeneratedScanner.scan(
                List.of(Paths.get("."), Paths.get("io/demo")), samplesRoot(), true, Set.of());
        assertEquals(8, findings.size());
    }

    @Test
    void duplicateScanPathsAreDeduped() throws Exception {
        List<Finding> findings = LLMGeneratedScanner.scan(
                List.of(Paths.get("io/demo"), Paths.get("io/demo")), samplesRoot(), true, Set.of());
        assertEquals(8, findings.size());
    }
}
