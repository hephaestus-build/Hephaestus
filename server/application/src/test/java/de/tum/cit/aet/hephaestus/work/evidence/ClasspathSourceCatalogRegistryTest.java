package de.tum.cit.aet.hephaestus.work.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ClasspathSourceCatalogRegistryTest extends BaseUnitTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-14T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void shouldLoadCurrentSourcesAndExactGovernanceDecisionsWhenResourcesAreValid() {
        var registry = new ClasspathSourceCatalogRegistry(mapper, clock);
        assertThat(registry.current().version()).isEqualTo(ClasspathSourceCatalogRegistry.CURRENT_VERSION);
        assertThat(registry.catalogDigest()).matches("[0-9a-f]{64}");
        assertThat(registry.current().sourcesFor("scm.file")).contains(new SourceKind("scm.repository.tree"));
        assertThat(registry.requireSource(new SourceKind("scm.repository.tree"))
                        .citation()
                        .commit())
                .isEqualTo(CitationRequirement.OPTIONAL);
        assertThat(registry.isSourceUsePermitted(
                        new SourceKind("scm.pull-request.diff"), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
    }

    @Test
    void shouldRejectUnknownKindsWhenNoSourceContractApplies() {
        var registry = new ClasspathSourceCatalogRegistry(mapper, clock);
        assertThatThrownBy(() -> registry.requireSource(new SourceKind("scm.unknown")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * A workspace admin reads the feedback of a work review on the admin routes, which read sources for operator
     * evidence review. That holds while every source permits both purposes alike; a source that differs needs its own
     * decision for those routes. A captured board differs: no admin route shows its results (ADR 0165).
     */
    @Test
    void shouldPermitOperatorEvidenceReviewWherePracticeFeedbackDeliveryIsPermitted() {
        var shipped = new ClasspathSourceCatalogRegistry(mapper, clock);
        var sources = shipped.current().sources();
        // A permission changes only where a decision starts, so these instants cover every period.
        var instants = new TreeSet<Instant>();
        for (var source : sources)
            for (var id : source.useDecisionIds()) {
                var decision = shipped.requireUseDecision(id);
                var decidedAt = Objects.requireNonNull(decision.decidedAt());
                instants.add(decidedAt.isAfter(decision.recordedAt()) ? decidedAt : decision.recordedAt());
            }
        var delivered = new HashSet<SourceKind>();
        var board = new SourceKind("design.work.elements");
        for (var instant : instants) {
            var registry = new ClasspathSourceCatalogRegistry(mapper, Clock.fixed(instant, ZoneOffset.UTC));
            for (var source : sources) {
                boolean delivery =
                        registry.isSourceUsePermitted(source.kind(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
                if (delivery) delivered.add(source.kind());
                assertThat(registry.isSourceUsePermitted(source.kind(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                        .as("%s at %s", source.kind(), instant)
                        .isEqualTo(delivery && !source.kind().equals(board));
            }
        }
        assertThat(delivered)
                .containsExactlyInAnyOrderElementsOf(
                        sources.stream().map(SourceContract::kind).toList());
    }

    @Test
    void shouldRejectUnknownFieldsWhenAResourceAddsUnreviewedSemantics() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        catalog.put("futureMeaning", true);
        assertThatThrownBy(() -> registry(catalog, read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE)))
                .hasMessageContaining("futureMeaning");
        catalog.remove("futureMeaning");
        ((ObjectNode) catalog.path("sources").get(0).path("citation")).put("futureMeaning", true);
        assertThatThrownBy(() -> registry(catalog, read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE)))
                .hasMessageContaining("futureMeaning");
    }

    @Test
    void shouldRejectMissingAndWrongPrimitiveTypesWhenCatalogIsMalformed() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        var source = (ObjectNode) catalog.path("sources").get(0);
        source.remove("defaultRequirement");
        assertThatThrownBy(() -> registry(catalog, read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE)))
                .hasMessageContaining("defaultRequirement");
        source.put("defaultRequirement", "true");
        assertThatThrownBy(() -> registry(catalog, read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE)))
                .hasMessageContaining("defaultRequirement");
    }

    @Test
    void shouldRejectAnotherVersionWhenResourcesDoNotMatchTheShippedContract() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE).put("version", "1.0.0");
        assertThatThrownBy(() -> registry(catalog, read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE)))
                .hasMessageContaining("unexpected version");
        var decisions =
                read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE).put("contractVersion", "1.0.0");
        assertThatThrownBy(() -> registry(read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE), decisions))
                .hasMessageContaining("unexpected contract version");
    }

    @Test
    void shouldRejectDuplicateSourcesAndDecisionsWhenIdentityIsRepeated() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        var sources = (ArrayNode) catalog.path("sources");
        sources.add(sources.get(0).deepCopy());
        assertThatThrownBy(() -> registry(catalog, read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE)))
                .hasMessageContaining("Duplicate source kind");
        var document = read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE);
        var decisions = (ArrayNode) document.path("decisions");
        decisions.add(decisions.get(0).deepCopy());
        assertThatThrownBy(() -> registry(read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE), document))
                .hasMessageContaining("Duplicate source-use decision");
    }

    @Test
    void shouldRejectMissingApprovalOrDecisionWhenGovernanceIsIncomplete() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        var document = read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE);
        ((ObjectNode) document.path("decisions").get(0)).putNull("reviewer");
        assertThatThrownBy(() -> registry(catalog, document)).hasMessageContaining("requires review metadata");
        var incomplete = read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE);
        ((ArrayNode) incomplete.path("decisions")).remove(0);
        assertThatThrownBy(() -> registry(catalog, incomplete)).hasMessageContaining("match the catalog exactly");
    }

    /** A decision names who reviewed it, so a contract never ships with a place that still waits for the name. */
    @Test
    void shouldNameTheReviewerOfEachDecision() throws IOException {
        for (var decision :
                read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE).path("decisions"))
            assertThat(decision.path("reviewer").asString())
                    .as(decision.path("id").asString())
                    .doesNotContain("PENDING", "<number>");
    }

    @Test
    void shouldRefuseEachUseThatTheSourceStatesItDoesNotHave() {
        var registry = new ClasspathSourceCatalogRegistry(
                mapper, Clock.fixed(Instant.parse("2100-01-01T00:00:00Z"), ZoneOffset.UTC));
        var permitted = Arrays.stream(SourceUsePurpose.values())
                .filter(purpose -> registry.isSourceUsePermitted(new SourceKind("design.work.elements"), purpose));
        assertThat(permitted)
                .containsExactlyInAnyOrder(
                        SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    @Test
    void shouldNotStartWhenAPurposeIsNeitherDecidedNorStatedAsUnused() throws IOException {
        var document = read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE);
        var purposes = (ArrayNode) document.path("unusedPurposes").get(0).path("purposes");
        purposes.remove(0);
        assertThatThrownBy(() -> registry(read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE), document))
                .hasMessageContaining("Each product purpose needs")
                .hasMessageContaining("design.work.elements");
        purposes.add("CONVERSATIONAL_MENTORING").add("AUTOMATED_PRACTICE_REVIEW");
        assertThatThrownBy(() -> registry(read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE), document))
                .hasMessageContaining("both decided and unused");
    }

    @Test
    void shouldKeepPermittingFromItsDecisionAndRejectAnotherPurposeWhenDecisionDoesNotAuthorizeUse() {
        var registry = new ClasspathSourceCatalogRegistry(mapper, clock);
        var decision = registry.requireUseDecision("use-docs-document-core-automated-review");
        var decidedAt = Objects.requireNonNull(decision.decidedAt());
        var farFuture = Instant.parse("2100-01-01T00:00:00Z");
        assertThat(decision.permitsAt(farFuture, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
        assertThat(decision.permitsAt(farFuture, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertThat(decision.permitsAt(decidedAt.minusNanos(1), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
    }

    @Test
    void shouldPermitFromTheLaterOfRecordedAtAndDecidedAt() {
        var shipped = new ClasspathSourceCatalogRegistry(mapper, clock)
                .requireUseDecision("use-docs-document-core-automated-review");
        var earlier = Instant.parse("2026-01-01T00:00:00Z");
        var later = Instant.parse("2026-02-01T00:00:00Z");
        var purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;

        for (var decision : List.of(withDates(shipped, earlier, later), withDates(shipped, later, earlier))) {
            assertThat(decision.permitsAt(later.minusNanos(1), purpose)).isFalse();
            assertThat(decision.permitsAt(later, purpose)).isTrue();
        }
    }

    @Test
    void shouldKeepAPredecessorSourceIdenticalWhenTheNextContractLeavesOutExpiresAt() throws IOException {
        var catalog = read("contracts/source-use/3.0.0/catalog.json");
        var decisions = read("contracts/source-use/3.0.0/source-use-decisions.json");
        var withoutExpiry = decisions.deepCopy();
        withoutExpiry.path("decisions").forEach(decision -> ((ObjectNode) decision).remove("expiresAt"));
        var kinds = new HashSet<SourceKind>();
        catalog.path("sources")
                .forEach(source -> kinds.add(new SourceKind(source.path("kind").asString())));

        assertThat(ClasspathSourceCatalogRegistry.identicalSources(catalog, withoutExpiry, catalog, decisions))
                .containsExactlyInAnyOrderElementsOf(kinds);

        var changed = withoutExpiry.deepCopy();
        var first = (ObjectNode) changed.path("decisions").get(0);
        first.put("reviewer", first.path("reviewer").asString() + " (changed)");
        assertThat(ClasspathSourceCatalogRegistry.identicalSources(catalog, changed, catalog, decisions))
                .hasSize(kinds.size() - 1);
    }

    private static SourceUseDecision withDates(SourceUseDecision decision, Instant recordedAt, Instant decidedAt) {
        return new SourceUseDecision(
                decision.id(),
                decision.sourceKind(),
                decision.purpose(),
                decision.basis(),
                decision.outcome(),
                decision.modelProcessor(),
                decision.retentionPolicy(),
                decision.erasurePolicy(),
                recordedAt,
                decision.reviewer(),
                decidedAt);
    }

    /** A change to an old source fails here: it then needs a new cut and an explicit upgrade, as these three had. */
    @Test
    void shouldKeepEveryOtherSourceOfEachEarlierContractIdenticalSoItsPinsStillRun() throws IOException {
        var registry = new ClasspathSourceCatalogRegistry(mapper, clock);
        var changed = Set.of("team.work.elements", "team.work.supporting", "design.work.elements");

        assertThat(ClasspathSourceCatalogRegistry.EARLIER_VERSIONS).containsExactly("3.0.0", "3.1.0", "3.2.0");
        for (String version : ClasspathSourceCatalogRegistry.EARLIER_VERSIONS) {
            var kinds = new ArrayList<SourceKind>();
            read("contracts/source-use/" + version + "/catalog.json")
                    .path("sources")
                    .forEach(source -> {
                        String kind = source.path("kind").asString();
                        if (!changed.contains(kind)) kinds.add(new SourceKind(kind));
                    });

            assertThat(kinds).as(version).isNotEmpty();
            assertThat(registry.acceptedSources(version)).as(version).containsExactlyInAnyOrderElementsOf(kinds);
            assertThat(registry.acceptsPin(version, kinds)).as(version).isTrue();
        }
    }

    @Test
    void shouldAcceptTheCurrentPinAndEachEarlierPinOnlyForUnchangedSources() {
        var registry = new ClasspathSourceCatalogRegistry(mapper, clock);
        var design = new SourceKind("design.work.elements");
        var core = new SourceKind("scm.pull-request.core");

        assertThat(registry.acceptsPin(ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE, List.of(design, core)))
                .isTrue();
        assertThat(registry.acceptsPin("3.2.0", List.of(core))).isTrue();
        assertThat(registry.acceptsPin("3.2.0", List.of(core, design))).isFalse();
        assertThat(registry.acceptsPin("3.0.0", List.of(core))).isTrue();
        assertThat(registry.acceptsPin("3.0.0", List.of(core, design))).isFalse();
        assertThat(registry.acceptsPin("2.0.0", List.of(core))).isFalse();
        assertThat(registry.acceptsPin("2.0.0", List.of())).isFalse();
    }

    @Test
    void shouldEndTheEarlierPinForASourceWhoseEntryOrDecisionChanged() throws IOException {
        var catalog = read(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        var decisions = read(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE);
        for (var source : catalog.path("sources")) {
            if (source.path("kind").asString().equals("scm.issue.core"))
                ((ObjectNode) source).put("description", "Another description");
        }
        for (var decision : decisions.path("decisions")) {
            if (decision.path("id").asString().equals("use-slack-conversation-thread-operator-review"))
                ((ObjectNode) decision).put("reviewer", "Another reviewer");
        }

        var registry = new ClasspathSourceCatalogRegistry(
                mapper,
                clock,
                new ByteArrayResource(mapper.writeValueAsBytes(catalog)),
                new ByteArrayResource(mapper.writeValueAsBytes(decisions)));

        assertThat(registry.acceptedSources("3.0.0"))
                .doesNotContain(new SourceKind("scm.issue.core"), new SourceKind("slack.conversation.thread"))
                .contains(new SourceKind("scm.pull-request.core"));
        assertThat(registry.acceptsPin("3.0.0", List.of(new SourceKind("scm.issue.core"))))
                .isFalse();
    }

    private ClasspathSourceCatalogRegistry registry(ObjectNode catalog, ObjectNode decisions) {
        return new ClasspathSourceCatalogRegistry(
                mapper,
                clock,
                new ByteArrayResource(mapper.writeValueAsBytes(catalog)),
                new ByteArrayResource(mapper.writeValueAsBytes(decisions)));
    }

    private ObjectNode read(String resource) throws IOException {
        try (InputStream input = new ClassPathResource(resource).getInputStream()) {
            return (ObjectNode) mapper.readTree(input);
        }
    }
}
