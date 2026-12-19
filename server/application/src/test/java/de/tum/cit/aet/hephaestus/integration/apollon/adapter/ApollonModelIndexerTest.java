package de.tum.cit.aet.hephaestus.integration.apollon.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotRefusedException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

class ApollonModelIndexerTest extends BaseUnitTest {

    private static final String ORDER = """
        {"id":"order","type":"class","position":{"x":0,"y":0},"width":80,"height":40,"data":{"name":"Order"}}\
        """;
    private static final String LINE = ORDER.replace("\"order\"", "\"line\"").replace("\"Order\"", "\"Line\"");
    private static final String EDGE = """
        {"id":"edge","type":"ClassComposition","source":"line","target":"order",
        "sourceHandle":"left","targetHandle":"right","data":{"points":[]}}\
        """;

    private final SnapshotIndexer indexer = new ApollonModelIndexer();

    @Test
    void shouldDeclareOnlyTheTeamModelKind() {
        assertThat(indexer.kinds()).containsExactly(new ItemKind("team.model"));
        assertThat(indexer.normalizer()).isEqualTo("apollon-model/1");
    }

    @Test
    void shouldAcceptAnEmptyAssessmentMap() {
        assertThat(index(model(ORDER, "", ",\"assessments\":{}"))).isEqualTo(index(model(ORDER, "", "")));
    }

    @Test
    void shouldIgnoreMeasuredAndInteractiveInEveryElement() {
        String measured = ORDER.replace("\"data\":", "\"measured\":{\"width\":90,\"height\":50},\"data\":");
        String metadata = """
            ,"interactive":{"elements":{"order":true},"relationships":{}}\
            """;

        assertThat(index(model(measured, "", metadata))).isEqualTo(index(model(ORDER, "", "")));
    }

    @Test
    void shouldRefuseADiagramIdBecauseItReadsTheLiveDiagram() {
        assertRefused(model(ORDER, "", ",\"id\":\"demo-diagram\""), SnapshotRefusal.CONTAINS_CREDENTIAL);
    }

    @Test
    void shouldMatchTheReferenceTextInOrderAndKeepItAcrossRepeatedReads() throws IOException {
        String document = fixture("apollon-v1.json");
        var first = index(document);
        var lines = new ArrayList<String>();
        for (int i = 0; i < first.elements().size(); i++) {
            lines.add("## Element " + (i + 1));
            lines.addAll(first.elements().get(i).text());
        }
        assertThat(String.join("\n", lines) + "\n").isEqualTo(fixture("apollon-v1-projection.txt"));
        assertThat(first.limitations()).isEmpty();
        assertThat(index(fixture("apollon-v2.json"))).isNotEqualTo(first);
        assertThat(index(document)).isEqualTo(first);
    }

    @Test
    void shouldKeepPackageAndMemberParentsAndQuoteANameOnOneLine() {
        String pkg = """
            {"id":"pkg","type":"package","position":{"x":0,"y":0},"width":100,"height":100,"data":{"name":"Shop"}}\
            """;
        String order =
                ORDER.replace("\"data\":", "\"parentId\":\"pkg\",\"data\":").replace("\"name\":\"Order\"", """
                    "name":"Or\\"der\\n## Element 99\\u2028","methods":[{"id":"method","name":"pay()","isAbstract":true}]\
                    """);

        assertThat(index(model(pkg + "," + order, "", "")).elements())
                .containsExactly(
                        new SnapshotIndex.Element("pkg", "uml.package", "Shop", null, List.of("Package \"Shop\"")),
                        new SnapshotIndex.Element(
                                "order",
                                "uml.class",
                                "Or\"der\n## Element 99\u2028",
                                "pkg",
                                List.of("Class \"Or\\\"der\\n## Element 99\\u2028\"", "Inside \"Shop\"")),
                        new SnapshotIndex.Element(
                                "method",
                                "uml.method",
                                "pay()",
                                "order",
                                List.of("Abstract method of class \"Or\\\"der\\n## Element 99\\u2028\": \"pay()\"")));
    }

    @Test
    void shouldRefuseAProjectionThatRepeatsLongNamesPastTheTextLimit() {
        String order = ORDER.replace("\"Order\"", "\"" + "x".repeat(200_000) + "\"");
        String edges = IntStream.range(0, 100)
                .mapToObj(i -> EDGE.replace("\"edge\"", "\"e" + i + "\""))
                .collect(Collectors.joining(","));

        assertRefused(model(order + "," + LINE, edges, ""), SnapshotRefusal.TOO_LARGE);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        ClassAggregation    | Aggregation: a hollow diamond at the target end.
        ClassBidirectional  | Association: a plain line.
        ClassComposition    | Composition: a filled diamond at the target end.
        ClassDependency     | Dependency: a dashed line with an arrow at the target end.
        ClassInheritance    | Inheritance: a hollow triangle at the target end.
        ClassRealization    | Realization: a dashed line with a hollow triangle at the target end.
        ClassUnidirectional | Directed association: an arrow at the target end.
        """)
    void shouldSayWhatEachRelationshipDrawsAndWhere(String type, String direction) {
        String edge = EDGE.replace("ClassComposition", type).replace("\"points\":[]", """
            "points":[],"sourceRole":"part","targetMultiplicity":"1","label":"drawn"
            """);

        assertThat(index(model(ORDER + "," + LINE, edge, "")).elements().getLast())
                .isEqualTo(new SnapshotIndex.Element(
                        "edge",
                        "uml.relationship",
                        "drawn",
                        null,
                        List.of(
                                "Relationship from \"Line\" to \"Order\". " + direction,
                                "Source end \"Line\": multiplicity not written, role \"part\".",
                                "Target end \"Order\": multiplicity \"1\", role not written.",
                                "Label \"drawn\"")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ActivityDiagram", "BPMN", "CommunicationDiagram", "ComponentDiagram", "DeploymentDiagram", "Flowchart",
                "ObjectDiagram", "PetriNet", "ReachabilityGraph", "Sfc", "SyntaxTree", "UseCaseDiagram"
            })
    void shouldRefuseEachOtherPublishedDiagramType(String type) {
        assertRefused(model(ORDER, "", "").replace("ClassDiagram", type), SnapshotRefusal.UNSUPPORTED_CONTENT);
    }

    static Stream<Arguments> refusedDocuments() throws IOException {
        String valid = model(ORDER, "", "");
        String member = LINE.replace(
                "\"name\":\"Line\"", "\"name\":\"Line\",\"attributes\":[{\"id\":\"order\",\"name\":\"x\"}]");
        String cycle = ORDER.replace("\"data\":", "\"parentId\":\"line\",\"data\":") + ","
                + LINE.replace("\"data\":", "\"parentId\":\"order\",\"data\":");
        String tooMany = IntStream.rangeClosed(0, 5_000)
                .mapToObj(i -> ORDER.replace("\"order\"", "\"n" + i + "\""))
                .collect(Collectors.joining(","));
        return Stream.of(
                Arguments.of(
                        "legacy model", fixture("apollon-v1-legacy-3.0.json"), SnapshotRefusal.UNSUPPORTED_VERSION),
                Arguments.of("future minor", valid.replace("4.2.0", "4.3.0"), SnapshotRefusal.UNSUPPORTED_VERSION),
                Arguments.of(
                        "assessment map has content",
                        model(ORDER, "", ",\"assessments\":{\"order\":{\"score\":1}}"),
                        SnapshotRefusal.CONTAINS_ASSESSMENTS),
                Arguments.of(
                        "credential inside an array",
                        model(ORDER, "", ",\"more\":[{\"writeToken\":\"synthetic-value\"}]"),
                        SnapshotRefusal.CONTAINS_CREDENTIAL),
                Arguments.of(
                        "unknown key",
                        model(ORDER, "", ",\"unexpected\":\"synthetic-value\""),
                        SnapshotRefusal.UNKNOWN_FIELD),
                Arguments.of(
                        "unknown key in geometry",
                        valid.replace("\"x\":0", "\"x\":0,\"unexpected\":1"),
                        SnapshotRefusal.UNKNOWN_FIELD),
                Arguments.of(
                        "integer too large for a coordinate",
                        valid.replace("\"x\":0", "\"x\":1" + "0".repeat(400)),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "unpublished diagram type",
                        valid.replace("ClassDiagram", "UnknownDiagram"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "unsupported node",
                        valid.replace("\"class\"", "\"objectName\""),
                        SnapshotRefusal.UNSUPPORTED_CONTENT),
                Arguments.of(
                        "unsupported edge",
                        model(ORDER + "," + LINE, EDGE.replace("ClassComposition", "ObjectLink"), ""),
                        SnapshotRefusal.UNSUPPORTED_CONTENT),
                Arguments.of("truncated JSON", valid.substring(0, valid.length() - 1), SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "duplicate key",
                        valid.replace("\"name\":\"Order\"", "\"name\":\"Order\",\"name\":\"Other\""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of("trailing JSON", valid + " {}", SnapshotRefusal.MALFORMED),
                Arguments.of("duplicate node id", model(ORDER + "," + ORDER, "", ""), SnapshotRefusal.MALFORMED),
                Arguments.of("member reuses node id", model(ORDER + "," + member, "", ""), SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "edge reuses member id",
                        model(
                                LINE.replace(
                                                "\"name\":\"Line\"",
                                                "\"name\":\"Line\",\"methods\":[{\"id\":\"edge\",\"name\":\"x\"}]")
                                        + "," + ORDER,
                                EDGE,
                                ""),
                        SnapshotRefusal.MALFORMED),
                Arguments.of("parent cycle", model(cycle, "", ""), SnapshotRefusal.MALFORMED),
                Arguments.of(
                        "unknown parent",
                        valid.replace("\"data\":", "\"parentId\":\"missing\",\"data\":"),
                        SnapshotRefusal.MALFORMED),
                Arguments.of("unknown edge end", model(ORDER, EDGE, ""), SnapshotRefusal.MALFORMED),
                Arguments.of("more than 2 MiB", valid + " ".repeat(2 * 1024 * 1024), SnapshotRefusal.TOO_LARGE),
                Arguments.of("more than 5,000 elements", model(tooMany, "", ""), SnapshotRefusal.TOO_LARGE));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedDocuments")
    void shouldRefuseTheWholeDocumentWithACodeAlone(String name, String document, SnapshotRefusal refusal) {
        assertRefused(document, refusal);
    }

    private void assertRefused(String document, SnapshotRefusal refusal) {
        assertThatThrownBy(() -> index(document))
                .isInstanceOfSatisfying(
                        SnapshotRefusedException.class,
                        rejected -> assertThat(rejected.refusal()).isEqualTo(refusal))
                .hasMessage(refusal.name())
                .hasNoCause();
    }

    private SnapshotIndex index(String document) {
        return indexer.index(document.getBytes(StandardCharsets.UTF_8));
    }

    private static String fixture(String name) throws IOException {
        return new ClassPathResource("team-review/" + name).getContentAsString(StandardCharsets.UTF_8);
    }

    private static String model(String nodes, String edges, String metadata) {
        return """
            {"version":"4.2.0","type":"ClassDiagram","title":"Shop","nodes":[%s],"edges":[%s]%s}\
            """.formatted(nodes, edges, metadata);
    }
}
