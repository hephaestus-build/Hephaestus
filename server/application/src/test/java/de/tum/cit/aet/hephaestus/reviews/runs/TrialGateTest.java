package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReads;
import de.tum.cit.aet.hephaestus.learning.version.ReviewLimit;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.learning.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JsonPointer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class TrialGateTest {
    private static final ItemKind PULL_REQUEST = new ItemKind("github.pull_request");

    private final ItemDescriptorRegistry items =
            new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor(), new IssueItemDescriptor()));
    private final TrialGate gate = new TrialGate(
            new ReviewGate(WorkflowFixtures.inUse(List.of()), items, ReviewSwitchFixtures.on()),
            items,
            new JsonMapper());

    @Test
    void shouldTryAVersionOfAPracticeOnWorkOfItsKind() {
        assertThatCode(() -> trial(DefinitionTestFixtures.definition(), PULL_REQUEST))
                .doesNotThrowAnyException();
        assertThat(refusalOf(DefinitionTestFixtures.definition(), new ItemKind("github.issue")))
                .isEqualTo(TrialRefusal.OTHER_KIND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/name", "/reviewedBy/by"})
    void shouldRefuseATrialOfAVersionThatThisReleaseCannotRead(String missing) {
        var practice = practice(DefinitionTestFixtures.definition());
        var current = practice.current();
        var stored = current.definition();
        var field = JsonPointer.compile(missing);
        ((ObjectNode) stored.at(field.head())).remove(field.last().getMatchingProperty());
        var old = new PracticeVersionFacts(
                current.workspaceId(),
                99,
                current.practiceId(),
                current.practiceSlug(),
                9,
                null,
                current.reviewDigest(),
                99,
                stored);
        assertThat(refusalOf(practice, old, PULL_REQUEST)).isEqualTo(TrialRefusal.CANNOT_RUN);
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewedByKind.class,
            names = {"PEOPLE", "NOBODY"})
    void shouldRefuseAPracticeThatHephaestusDoesNotReview(ReviewedByKind by) {
        var limit =
                by == ReviewedByKind.PEOPLE ? new ReviewLimit("MANUAL_REVIEW", "People review this practice.") : null;
        var original = DefinitionTestFixtures.definition();
        assertThat(refusalOf(
                        new PracticeDefinition(
                                original.name(),
                                original.reviewOn(),
                                null,
                                original.about(),
                                original.reads(),
                                new ReviewedBy(by, limit, List.of()),
                                original.criteria(),
                                null,
                                true,
                                original.guidance()),
                        PULL_REQUEST))
                .isEqualTo(TrialRefusal.NOT_REVIEWED_BY_HEPHAESTUS);
    }

    @Test
    void shouldRefuseAPracticeWhoseEventsOrSourcesTheKindDoesNotHave() {
        var original = DefinitionTestFixtures.definition();
        assertThat(refusalOf(
                        DefinitionTestFixtures.withReviewOn(original, new ReviewOn(List.of("submitted"), Map.of())),
                        PULL_REQUEST))
                .isEqualTo(TrialRefusal.UNOFFERED_CAPABILITIES);
        var undeclared = new PracticeReads(Stream.concat(
                        original.reads().sources().stream(),
                        Stream.of(new PracticeReadSource(new SourceKind("outline.documents"), ReadNeed.OPTIONAL)))
                .toList());
        assertThat(refusalOf(
                        new PracticeDefinition(
                                original.name(),
                                original.reviewOn(),
                                original.appliesWhen(),
                                original.about(),
                                undeclared,
                                original.reviewedBy(),
                                original.criteria(),
                                original.script(),
                                original.commentAtPlace(),
                                original.guidance()),
                        PULL_REQUEST))
                .isEqualTo(TrialRefusal.UNCAPTURABLE_READS);
    }

    private void trial(PracticeDefinition definition, ItemKind kind) {
        var practice = practice(definition);
        trial(practice, practice.current(), kind);
    }

    private void trial(PracticeFacts practice, PracticeVersionFacts version, ItemKind kind) {
        var workspace = new Workspace();
        workspace.setId(1L);
        workspace.resume();
        workspace.getFeatures().setPracticesEnabled(true);
        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        var snapshot = ItemFixtures.snapshot(new ItemRef(1, 1, kind, null), Map.of())
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, "test", 1L))
                .label(ItemFixtures.label()
                        .itemId(1)
                        .title("Review")
                        .noun("Pull request")
                        .number(1)
                        .container("project")
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
        gate.require(WorkspacePortFixtures.reviewWorkspace(workspace), snapshot, practice, version);
    }

    private @Nullable TrialRefusal refusalOf(PracticeDefinition definition, ItemKind kind) {
        var practice = practice(definition);
        return refusalOf(practice, practice.current(), kind);
    }

    private @Nullable TrialRefusal refusalOf(PracticeFacts practice, PracticeVersionFacts version, ItemKind kind) {
        var refused = new ReviewRequestRejected[1];
        assertThatThrownBy(() -> trial(practice, version, kind))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, rejected -> refused[0] = rejected);
        var detail = refused[0].getBody().getDetail();
        return Arrays.stream(TrialRefusal.values())
                .filter(refusal -> refusal.label().text().equals(detail))
                .findFirst()
                .orElse(null);
    }

    private static PracticeFacts practice(PracticeDefinition definition) {
        return ReviewTestData.practice(1, 1, "practice", definition);
    }
}
