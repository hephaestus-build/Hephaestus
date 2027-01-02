package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.about;
import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.onItem;
import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.requiring;
import static de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.requests.GateDecision;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowFixtures;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class ReviewGateTest {
    private static final ItemKind PULL_REQUEST = new ItemKind("github.pull_request");

    private final List<WorkflowInUse> stored = new ArrayList<>();
    // The registered descriptors: the gate reads the same roles and parts as the capture.
    private final ReviewGate gate = new ReviewGate(
            WorkflowFixtures.inUse(stored),
            new ItemDescriptorRegistry(
                    List.of(
                            new PullRequestItemDescriptor(),
                            new GitLabMergeRequestDescriptor(),
                            new IssueItemDescriptor()),
                    ToolManifests.all()),
            ReviewSwitchFixtures.on());
    private final Workspace workspace = workspace();

    @ParameterizedTest
    @ValueSource(strings = {"github.pull_request", "gitlab.merge_request"})
    void shouldStartAtTheEventsOfTheWorkflowInTheWordsOfEachTool(String kind) {
        stored.add(workflow("code", "opened", "ready_for_review", "new_version"));
        Function<String, GateDecision> happened = event -> gate.evaluate(
                WorkspacePortFixtures.reviewWorkspace(workspace),
                snapshot(new ItemKind(kind), Map.of()),
                ReviewOrigin.EVENT,
                Set.of(EventType.of(event)),
                Set.of(),
                List.of());
        assertThat(started(happened.apply("ready_for_review"))).containsExactly("code");
        assertThat(started(happened.apply("new_version"))).containsExactly("code");
        assertThat(started(happened.apply("merged"))).isEmpty();
    }

    @Test
    void shouldStartNothingByAnEventWhileTheWorkIsADraft() {
        stored.add(workflow("code", "opened"));
        var draft = Map.of("draftStatus", "DRAFT");
        assertThat(started(event(draft, "opened"))).isEmpty();
        assertThat(started(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(PULL_REQUEST, draft),
                        ReviewOrigin.EVENT,
                        Set.of(EventType.OPENED),
                        Set.of("code"),
                        List.of())))
                .isEmpty();
        assertThat(started(request(draft))).containsExactly("code");
    }

    @Test
    void shouldStartWhatEveryJoinedOccasionStarts() {
        stored.addAll(List.of(workflow("opened", "opened"), workflow("pushed", "new_version")));
        assertThat(started(event(Map.of(), "new_version"))).containsExactly("pushed");
        assertThat(started(event(Map.of(), "opened", "new_version"))).containsExactly("opened", "pushed");
    }

    @Test
    void shouldAlsoStartWhatAnEarlierOccasionStillOwes() {
        stored.addAll(List.of(workflow("owed", "opened"), workflow("other", "opened")));
        assertThat(started(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(PULL_REQUEST, Map.of()),
                        ReviewOrigin.EVENT,
                        Set.of(EventType.CARRIED),
                        Set.of("owed"),
                        List.of())))
                .containsExactly("owed");
    }

    @Test
    void shouldStartOnlyTheWorkflowsThatTheRequestNames() {
        stored.addAll(List.of(workflow("first", "opened"), workflow("second", "opened")));
        assertThat(started(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(PULL_REQUEST, Map.of()),
                        ReviewOrigin.REQUEST,
                        Set.of(),
                        Set.of(),
                        List.of("second"))))
                .containsExactly("second");
    }

    /** Without this, a Review would open work of which the questions can read nothing. */
    @Test
    void shouldLeaveOutAWorkflowThatTheToolCannotServe() {
        stored.addAll(List.of(
                workflow("served", "opened"),
                requiring(workflow("commits", "opened"), "commit"),
                requiring(workflow("unknown-part", "opened"), "transcript"),
                onItem(workflow("other-kind", "opened"), "issue")));
        assertThat(started(request(Map.of()))).containsExactly("served", "commits");
    }

    /** Nobody reviews an issue, so a question about its reviewer has nobody to ask about. */
    @Test
    void shouldLeaveOutAWorkflowAboutARoleThatTheWorkDoesNotHave() {
        var ofIssues = onItem(workflow("about-its-author", "opened"), "issue");
        stored.addAll(List.of(
                ofIssues, about(onItem(workflow("unknown-role", "opened"), "issue"), AboutRole.REVIEWER)));
        assertThat(started(gate.evaluate(
                        WorkspacePortFixtures.reviewWorkspace(workspace),
                        snapshot(new ItemKind("github.issue"), Map.of()),
                        ReviewOrigin.REQUEST,
                        Set.of(),
                        Set.of(),
                        List.of())))
                .containsExactly("about-its-author");
    }

    @ParameterizedTest
    @EnumSource(ReviewOrigin.class)
    void shouldRefuseOnlyTheDisabledWayToStartAReview(ReviewOrigin origin) {
        stored.add(workflow("code", "opened"));
        boolean event = origin == ReviewOrigin.EVENT;
        workspace.getFeatures().setPracticeReviewEventEnabled(!event);
        workspace.getFeatures().setPracticeReviewRequestEnabled(event);
        assertThat(opened(origin))
                .isInstanceOfSatisfying(
                        GateDecision.Skip.class,
                        skip -> assertThat(skip.eventReason()).isEqualTo(ReviewRequestReason.GATE_WITHHELD));
        workspace.getFeatures().setPracticeReviewEventEnabled(event);
        workspace.getFeatures().setPracticeReviewRequestEnabled(!event);
        assertThat(opened(origin)).isInstanceOf(GateDecision.Run.class);
    }

    @Test
    void shouldSayThatNoWorkflowReviewsTheWork() {
        assertThat(opened(ReviewOrigin.EVENT))
                .isInstanceOfSatisfying(
                        GateDecision.Skip.class,
                        skip -> assertThat(skip.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE));
    }

    @Test
    void shouldRefuseWorkOfAnotherWorkspace() {
        workspace.setId(2L);
        assertThatThrownBy(() -> request(Map.of())).isInstanceOf(InvalidInputException.class);
    }

    private GateDecision opened(ReviewOrigin origin) {
        return gate.evaluate(
                WorkspacePortFixtures.reviewWorkspace(workspace),
                snapshot(PULL_REQUEST, Map.of()),
                origin,
                Set.of(EventType.OPENED),
                Set.of(),
                List.of());
    }

    private GateDecision request(Map<String, String> state) {
        return gate.evaluate(
                WorkspacePortFixtures.reviewWorkspace(workspace),
                snapshot(PULL_REQUEST, state),
                ReviewOrigin.REQUEST,
                Set.of(),
                Set.of(),
                List.of());
    }

    private GateDecision event(Map<String, String> state, String... occasions) {
        return gate.evaluate(
                WorkspacePortFixtures.reviewWorkspace(workspace),
                snapshot(PULL_REQUEST, state),
                ReviewOrigin.EVENT,
                Arrays.stream(occasions).map(EventType::of).collect(Collectors.toSet()),
                Set.of(),
                List.of());
    }

    private static List<String> started(GateDecision decision) {
        return decision instanceof GateDecision.Run(var workflows)
                ? workflows.stream().map(WorkflowInUse::key).toList()
                : List.of();
    }

    private static Workspace workspace() {
        var ws = new Workspace();
        ws.setId(1L);
        ws.resume();
        ws.getFeatures().setPracticesEnabled(true);
        return ws;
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
}
