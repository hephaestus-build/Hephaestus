package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.StoppedWorkflowsEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewGate;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSwitchFixtures;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The report uses the real gate, so what it names agrees with what the gate refuses. */
class StoppedWorkflowsTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final ReviewModelBindings models = mock(ReviewModelBindings.class);
    private final ItemDescriptorRegistry items = new ItemDescriptorRegistry(
            List.of(new PullRequestItemDescriptor(), new CapturedBoardDescriptor(), new FigmaFileDescriptor()),
            ToolManifests.all());
    private final ReviewGate gate = new ReviewGate(mock(WorkflowsInUse.class), items, ReviewSwitchFixtures.on());
    private final StoppedWorkflows stopped =
            new StoppedWorkflows(WorkspacePortFixtures.queries(workspaces), gate, items, models);
    private final Workspace workspace = new Workspace();

    @BeforeEach
    void startWithoutProblems() {
        workspace.setId(WORKSPACE);
        workspace.resume();
        workspace.getFeatures().setPracticesEnabled(true);
        workspace.getFeatures().setPracticeReviewEventEnabled(true);
        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        lenient().when(workspaces.findById(WORKSPACE)).thenReturn(Optional.of(workspace));
        model(new FrozenModel("1", "openai", "review-model", null, Map.of()));
    }

    @Test
    void reportsOnlyWorkflowsThatNoToolCanRun() {
        var unknown = new WorkflowInUse(
                WORKSPACE, "unknown", "Unknown", 3, "missing", Set.of(), Set.of(), Set.of(), Set.of(), false, null);
        var missing = new WorkflowInUse(
                WORKSPACE,
                "missing",
                "Missing",
                4,
                "pull_request",
                Set.of(),
                Set.of("missing-part"),
                Set.of(),
                Set.of(),
                false,
                null);
        assertThat(stopped.problems(WORKSPACE, List.of(workflow(1, "runs"), unknown, missing)))
                .containsExactly(
                        problem(Code.UNOFFERED_CAPABILITIES, Severity.WARNING, "unknown"),
                        problem(Code.UNCAPTURABLE_READS, Severity.WARNING, "missing"));
    }

    @Test
    void shouldNameOnlyWorkflowsThatNeedAModel() {
        model(null);
        var script = new WorkflowInUse(
                WORKSPACE, "script", "Script", 2, "pull_request", Set.of(), Set.of(), Set.of(), Set.of(), false, null);
        assertThat(stopped.problems(WORKSPACE, List.of(workflow(1, "first"), script)))
                .containsExactly(problem(Code.NO_MODEL, Severity.CRITICAL, "first"));
    }

    @Test
    void shouldTellReviewsThatAreOffFromReviewsThatOnlyStartOnRequest() {
        var workflows = List.of(workflow(1, "runs"));

        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        assertThat(stopped.problems(WORKSPACE, workflows))
                .containsExactly(problem(Code.AUTOMATIC_REVIEWS_OFF, Severity.WARNING, "runs"));

        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        assertThat(stopped.problems(WORKSPACE, workflows))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "runs"));

        workspace.getFeatures().setPracticeReviewEventEnabled(true);
        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        workspace.getFeatures().setPracticesEnabled(false);
        assertThat(stopped.problems(WORKSPACE, workflows))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "runs"));
    }

    @Test
    void shouldNameTheWorkflowWithoutAnEventOnlyWhenRequestedReviewsAreOff() {
        var workflows = List.of(
                workflow(1, "with-event"),
                new WorkflowInUse(
                        WORKSPACE,
                        "without-event",
                        "Manual",
                        2,
                        "pull_request",
                        Set.of(),
                        Set.of(),
                        Set.of(),
                        Set.of(),
                        true,
                        null));

        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        assertThat(stopped.problems(WORKSPACE, workflows))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "without-event"));
        assertThat(stopped.problems(WORKSPACE, List.of(workflows.getFirst()))).isEmpty();

        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        assertThat(stopped.problems(WORKSPACE, workflows))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "with-event", "without-event"));

        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        assertThat(stopped.problems(WORKSPACE, workflows))
                .containsExactly(problem(Code.AUTOMATIC_REVIEWS_OFF, Severity.WARNING, "with-event"));
        assertThat(stopped.problems(WORKSPACE, List.of(workflows.getLast()))).isEmpty();
    }

    @Test
    void shouldCountEachStoppedWorkflowAndNameTheFirstTwenty() {
        model(null);
        var workflows = LongStream.rangeClosed(1, 21)
                .mapToObj(id -> workflow(id, "practice-" + id))
                .toList();

        assertThat(stopped.problems(WORKSPACE, workflows))
                .singleElement()
                .satisfies(problem -> assertThat(problem.evidence())
                        .isEqualTo(new StoppedWorkflowsEvidenceDTO(
                                21,
                                workflows.stream()
                                        .limit(20)
                                        .map(WorkflowInUse::key)
                                        .toList())));
    }

    private void model(@Nullable FrozenModel model) {
        lenient()
                .when(models.models(WORKSPACE, Collections.singletonList(null)))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, model)));
    }

    private static Problem problem(Code code, Severity severity, String... workflowKeys) {
        return new Problem(
                code,
                severity,
                new StoppedWorkflowsEvidenceDTO(workflowKeys.length, List.of(workflowKeys)),
                "get_workflow_adoption");
    }

    private static WorkflowInUse workflow(long id, String key) {
        return new WorkflowInUse(
                WORKSPACE, key, key, id, "pull_request", Set.of("opened"), Set.of(), Set.of(), Set.of(), true, null);
    }
}
