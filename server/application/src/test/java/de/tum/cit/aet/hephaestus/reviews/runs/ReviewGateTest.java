package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCaptureFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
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
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
class ReviewGateTest {
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    // The registered descriptors: selection reads the same offered events and roles as authoring and capture.
    private final ItemDescriptorRegistry items = new ItemDescriptorRegistry(
            List.of(new PullRequestItemDescriptor(), new PullRequestReviewItemDescriptor(), new IssueItemDescriptor()));
    private final ReviewGate gate = new ReviewGate(practices, items, new JsonMapper(), ReviewSwitchFixtures.on());
    private final Workspace workspace = workspace();

    @ParameterizedTest
    @ValueSource(strings = {"github.pull_request", "gitlab.merge_request"})
    void selectsTheSamePracticeWhenAChangeBecomesReadyAndAgainOnAPush(String kind) {
        var definition = DefinitionTestFixtures.withReviewOn(
                DefinitionTestFixtures.definition(),
                new ReviewOn(List.of("opened", "ready_for_review", "new_version"), Map.of()));
        var candidate = new ReviewGate.Candidate(practice(1, definition), definition);
        var ws = WorkspacePortFixtures.reviewWorkspace(workspace);
        assertThat(ReviewGate.select(
                        ws,
                        Map.of("draftStatus", "DRAFT"),
                        ReviewOrigin.EVENT,
                        Set.of(new ItemEventName(kind + ".opened")),
                        Set.of(),
                        List.of(candidate)))
                .isInstanceOf(GateDecision.Skip.class);
        for (String event : List.of("ready", "synchronized")) {
            assertThat(ReviewGate.select(
                            ws,
                            Map.of("draftStatus", "NOT_DRAFT"),
                            ReviewOrigin.EVENT,
                            Set.of(new ItemEventName(kind + "." + event)),
                            Set.of(),
                            List.of(candidate)))
                    .isInstanceOfSatisfying(
                            GateDecision.Run.class,
                            run -> assertThat(run.matchedPractices()).containsExactly(candidate.practice()));
        }
        assertThat(ReviewGate.select(
                        ws,
                        Map.of(),
                        ReviewOrigin.EVENT,
                        Set.of(new ItemEventName("github.issue.opened")),
                        Set.of(),
                        List.of(candidate)))
                .isInstanceOf(GateDecision.Skip.class);
    }

    @ParameterizedTest
    @EnumSource(ReviewOrigin.class)
    void shouldRefuseOnlyTheDisabledWayToStartAReview(ReviewOrigin origin) {
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request")))
                .thenReturn(List.of(practice(1, DefinitionTestFixtures.definition())));
        workspace.getFeatures().setPracticeReviewEventEnabled(origin != ReviewOrigin.EVENT);
        workspace.getFeatures().setPracticeReviewRequestEnabled(origin == ReviewOrigin.EVENT);
        var event = new ItemEventName("github.pull_request.opened");
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        origin,
                        occasions(event),
                        Set.of(),
                        List.of()))
                .isInstanceOfSatisfying(
                        GateDecision.Skip.class,
                        skip -> assertThat(skip.eventReason()).isEqualTo(ReviewRequestReason.GATE_WITHHELD));
        workspace.getFeatures().setPracticeReviewEventEnabled(origin == ReviewOrigin.EVENT);
        workspace.getFeatures().setPracticeReviewRequestEnabled(origin != ReviewOrigin.EVENT);
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        origin,
                        occasions(event),
                        Set.of(),
                        List.of()))
                .isInstanceOf(GateDecision.Run.class);
    }

    @Test
    void shouldSkipAPracticeWhenTheItemDoesNotDeclareARequiredSource() {
        var original = DefinitionTestFixtures.definition();
        var unreadable = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                new PracticeReads(Stream.concat(
                                original.reads().sources().stream(),
                                Stream.of(
                                        new PracticeReadSource(new SourceKind("outline.documents"), ReadNeed.OPTIONAL)))
                        .toList()),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.commentAtPlace(),
                original.guidance());
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request")))
                .thenReturn(List.of(practice(1, unreadable)));
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        ReviewOrigin.EVENT,
                        Set.of(new ItemEventName("github.pull_request.opened")),
                        Set.of(),
                        List.of()))
                .isInstanceOfSatisfying(
                        GateDecision.Skip.class,
                        skip -> assertThat(skip.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE));
    }

    @Test
    void shouldSelectWhatEveryOccasionOfTheWindowSelects() {
        var original = DefinitionTestFixtures.definition();
        var onPush = new PracticeDefinition(
                original.name(),
                new ReviewOn(List.of("new_version"), Map.of()),
                original.appliesWhen(),
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.commentAtPlace(),
                original.guidance());
        var opened = practice(1, original);
        var pushed = practice(2, onPush);
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request"))).thenReturn(List.of(opened, pushed));
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        ReviewOrigin.EVENT,
                        Set.of(new ItemEventName("github.pull_request.synchronized")),
                        Set.of(),
                        List.of()))
                .isInstanceOfSatisfying(
                        GateDecision.Run.class,
                        run -> assertThat(run.matchedPractices()).containsExactly(pushed));
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        ReviewOrigin.EVENT,
                        Set.of(
                                new ItemEventName("github.pull_request.opened"),
                                new ItemEventName("github.pull_request.synchronized")),
                        Set.of(),
                        List.of()))
                .isInstanceOfSatisfying(
                        GateDecision.Run.class,
                        run -> assertThat(run.matchedPractices()).containsExactly(opened, pushed));
    }

    @Test
    void shouldAdmitAnEventWhenThePracticeMatches() {
        var p = practice(1, DefinitionTestFixtures.definition());
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request"))).thenReturn(List.of(p));
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        ReviewOrigin.EVENT,
                        Set.of(new ItemEventName("github.pull_request.opened")),
                        Set.of(),
                        List.of()))
                .isInstanceOf(GateDecision.Run.class);
    }

    @Test
    void peopleAndNobodyAreNotExecutedByHephaestus() {
        for (var by : List.of(ReviewedByKind.PEOPLE, ReviewedByKind.NOBODY)) {
            var original = DefinitionTestFixtures.definition();
            var definition = new PracticeDefinition(
                    original.name(),
                    original.reviewOn(),
                    null,
                    original.about(),
                    original.reads(),
                    new ReviewedBy(
                            by,
                            by == ReviewedByKind.PEOPLE
                                    ? new ReviewLimit("MANUAL_REVIEW", "People review this practice.")
                                    : null,
                            List.of()),
                    original.criteria(),
                    null,
                    true,
                    original.guidance());
            when(practices.inUseForKind(1L, new ItemKind("github.pull_request")))
                    .thenReturn(List.of(practice(1, definition)));
            assertThat(gate.evaluate(
                            WorkspacePortFixtures.reviewWorkspace(workspace),
                            snapshot(Map.of()),
                            ReviewOrigin.EVENT,
                            Set.of(new ItemEventName("github.pull_request.opened")),
                            Set.of(),
                            List.of()))
                    .isInstanceOf(GateDecision.Skip.class);
        }
    }

    @ParameterizedTest
    @EnumSource(ReviewOrigin.class)
    void shouldSelectNoBundledPracticeThatPeopleReview(ReviewOrigin origin) {
        workspace.getFeatures().setPracticeReviewEventEnabled(true);
        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        var peoplePractices = ScmCaptureFixtures.bundledPractices().entrySet().stream()
                .filter(entry -> entry.getValue().definition().reviewedBy().by() == ReviewedByKind.PEOPLE)
                .toList();

        assertThat(peoplePractices)
                .extracting(Map.Entry::getKey)
                .containsExactlyInAnyOrder(
                        "triages-the-issue-with-labels-and-ownership", "issue-closed-with-unmet-outcome");
        long id = 0;
        for (var entry : peoplePractices) {
            var definition = entry.getValue().definition();
            assertThat(definition.reviewedBy().humanReason()).as(entry.getKey()).isNotNull();
            assertThat(definition.script()).as(entry.getKey()).isNull();
            var descriptor = entry.getValue().kind().descriptors(items.all()).getFirst();
            var kind = descriptor.kind();
            var practice = ReviewTestData.practice(1, ++id, entry.getKey(), definition, kind);
            when(practices.inUseForKind(1L, kind)).thenReturn(List.of(practice));
            // The practice's own event and an unfiltered state: only who reviews it keeps it from running.
            assertThat(definition.reviewOn().state()).as(entry.getKey()).isEmpty();
            var event = descriptor.events().stream()
                    .map(option -> option.name())
                    .filter(name -> definition.reviewOn().events().contains(name.common()))
                    .findFirst()
                    .orElseThrow();
            assertThat(gate.evaluate(
                            WorkspacePortFixtures.reviewWorkspace(workspace),
                            snapshot(kind, Map.of()),
                            origin,
                            occasions(event),
                            Set.of(),
                            List.of()))
                    .as(entry.getKey())
                    .isInstanceOfSatisfying(
                            GateDecision.Skip.class,
                            skip -> assertThat(skip.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE));
        }
    }

    @Test
    void automaticStateFiltersDoNotExcludeARequestedReview() {
        var original = DefinitionTestFixtures.definition();
        var d = new PracticeDefinition(
                original.name(),
                new ReviewOn(original.reviewOn().events(), Map.of("state", Set.of("open"))),
                null,
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                null,
                true,
                original.guidance());
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request"))).thenReturn(List.of(practice(1, d)));
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of("state", "closed")),
                        ReviewOrigin.EVENT,
                        Set.of(new ItemEventName("github.pull_request.opened")),
                        Set.of(),
                        List.of()))
                .isInstanceOf(GateDecision.Skip.class);
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of("state", "closed")),
                        ReviewOrigin.REQUEST,
                        Set.of(),
                        Set.of(),
                        List.of()))
                .isInstanceOf(GateDecision.Run.class);
    }

    @Test
    void selectsOnlyRequestedPractices() {
        var first = practice(1, DefinitionTestFixtures.definition());
        var second = practice(2, DefinitionTestFixtures.definition());
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request"))).thenReturn(List.of(first, second));
        var result = gate.evaluate(
                WorkspacePortFixtures.reviewWorkspace(workspace),
                snapshot(Map.of()),
                ReviewOrigin.REQUEST,
                Set.of(),
                Set.of(),
                List.of(2L));
        assertThat(result)
                .isInstanceOfSatisfying(
                        GateDecision.Run.class,
                        r -> assertThat(r.matchedPractices()).containsExactly(second));
    }

    @Test
    void shouldNotSelectAStoppedPracticeForARequestOrABackfill() {
        var active = practice(1, DefinitionTestFixtures.definition());
        var stopped = ReviewTestData.stopped(practice(2, DefinitionTestFixtures.definition()));
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request"))).thenReturn(List.of(active, stopped));
        for (var origin : List.of(ReviewOrigin.REQUEST, ReviewOrigin.BACKFILL))
            assertThat(gate.evaluate(
                            WorkspacePortFixtures.reviewWorkspace(workspace),
                            snapshot(Map.of()),
                            origin,
                            Set.of(),
                            Set.of(),
                            List.of()))
                    .as(origin.name())
                    .isInstanceOfSatisfying(
                            GateDecision.Run.class,
                            run -> assertThat(run.matchedPractices()).containsExactly(active));
    }

    @Test
    void shouldSelectPracticesBeforeRecipientSpecificModelBinding() {
        var practice = practice(1, DefinitionTestFixtures.definition());
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request"))).thenReturn(List.of(practice));
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        ReviewOrigin.REQUEST,
                        Set.of(),
                        Set.of(),
                        List.of()))
                .isInstanceOf(GateDecision.Run.class);
    }

    @Test
    void rejectsForeignWorkspaceItems() {
        workspace.setId(2L);
        assertThatThrownBy(() -> gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        ReviewOrigin.REQUEST,
                        Set.of(),
                        Set.of(),
                        List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(ReviewOrigin.class)
    void shouldNotSelectAPracticeWhoseEventsTheItemKindDoesNotOffer(ReviewOrigin origin) {
        // A migrated pull request practice bound only to an event of a submitted review: no review could run it.
        var unrunnable = practice(
                1,
                DefinitionTestFixtures.withReviewOn(
                        DefinitionTestFixtures.definition(), new ReviewOn(List.of("submitted"), Map.of())));
        var runnable = practice(2, DefinitionTestFixtures.definition());
        when(practices.inUseForKind(1L, new ItemKind("github.pull_request"))).thenReturn(List.of(unrunnable, runnable));

        assertThat(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(Map.of()),
                        origin,
                        Set.of(new ItemEventName("github.pull_request.opened")),
                        Set.of(),
                        List.of()))
                .isInstanceOfSatisfying(
                        GateDecision.Run.class,
                        run -> assertThat(run.matchedPractices()).containsExactly(runnable));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/name", "/reviewedBy/by"})
    void shouldRefuseATrialOfAVersionThatThisReleaseCannotRead(String missing) {
        var practice = practice(1, DefinitionTestFixtures.definition());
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

        assertThat(gate.trial(WorkspacePortFixtures.reviewWorkspace(workspace), snapshot(Map.of()), practice, old))
                .isInstanceOfSatisfying(
                        GateDecision.Skip.class,
                        skip -> assertThat(skip.trialRefusal()).isEqualTo(TrialRefusal.CANNOT_RUN));
    }

    private static PracticeFacts practice(long id, PracticeDefinition d) {
        return ReviewTestData.practice(1, id, "practice-" + id, d);
    }

    private static Workspace workspace() {
        var ws = new Workspace();
        ws.setId(1L);
        ws.resume();
        ws.getFeatures().setPracticesEnabled(true);
        return ws;
    }

    private static ItemSnapshot snapshot(Map<String, String> state) {
        return snapshot(new ItemKind("github.pull_request"), state);
    }

    private static ItemSnapshot snapshot(ItemKind kind, Map<String, String> state) {
        return ItemFixtures.snapshot(new ItemRef(1, 1, kind, null), state)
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
    }

    private static Set<ItemEventName> occasions(@Nullable ItemEventName event) {
        return event == null ? Set.of() : Set.of(event);
    }
}
