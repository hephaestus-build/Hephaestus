package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReads;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.learning.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.StoppedPracticesEvidenceDTO;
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
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The report uses the real gate, so what it names agrees with what the gate refuses. */
class StoppedPracticesTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final PracticeDefinition REVIEWED = DefinitionTestFixtures.definition();

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final ReviewModelBindings models = mock(ReviewModelBindings.class);
    private final ItemDescriptorRegistry items = new ItemDescriptorRegistry(
            List.of(new PullRequestItemDescriptor(), new CapturedBoardDescriptor(), new FigmaFileDescriptor()),
            ToolManifests.all());
    private final PracticeWorkflows workflows = mock(PracticeWorkflows.class);
    private final StoppedPractices stopped = new StoppedPractices(
            WorkspacePortFixtures.queries(workspaces),
            new ReviewGate(
                    mock(ReviewPracticeQueries.class),
                    items,
                    ToolManifests.all(),
                    new JsonMapper(),
                    ReviewSwitchFixtures.on()),
            items,
            models,
            workflows);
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
    void reportsOnlyDesignPracticesThatNeitherAFileNorASubmissionCanRun() {
        var board = design(1, "board", "design.work.elements", false);
        var file = design(2, "file", "design.file.node", true);
        var impossible = design(3, "missing", "design.work.elements", true);
        assertThat(stopped.problems(WORKSPACE, List.of(board, file, impossible)))
                .containsExactly(problem(Code.UNCAPTURABLE_READS, Severity.WARNING, "missing"));
    }

    private static PracticeFacts design(long id, String slug, String source, boolean connected) {
        var design = new PracticeDefinition(
                REVIEWED.name(),
                new ReviewOn(connected ? List.of("new_version") : List.of(), Map.of()),
                null,
                connected ? REVIEWED.about() : null,
                new PracticeReads(List.of(new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED))),
                REVIEWED.reviewedBy(),
                REVIEWED.criteria(),
                null,
                connected,
                REVIEWED.guidance());
        return ReviewTestData.practice(WORKSPACE, id, slug, design, FigmaFileDescriptor.FILE);
    }

    @Test
    void shouldReportNothingWhenEachPracticeCanRun() {
        assertThat(stopped.problems(WORKSPACE, List.of(practice(1, "runs", REVIEWED))))
                .isEmpty();
    }

    @Test
    void shouldNameThePracticesThatAMissingModelStops() {
        model(null);

        var first = practice(1, "first", REVIEWED);
        var second = practice(2, "second", REVIEWED);
        var workflow = new WorkflowContentDTO(
                "check", "a".repeat(64), Map.of(), new WorkflowMetaDTO("Check", List.of(), List.of()));
        when(workflows.forVersions(
                        WORKSPACE, Set.of(first.current().id(), second.current().id())))
                .thenReturn(Map.of(first.current().id(), workflow));
        assertThat(stopped.problems(WORKSPACE, List.of(first, second)))
                .containsExactly(problem(Code.NO_MODEL, Severity.CRITICAL, "second"));
    }

    @Test
    void shouldTellReviewsThatAreOffFromReviewsThatOnlyStartOnRequest() {
        var practices = List.of(practice(1, "runs", REVIEWED));

        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        assertThat(stopped.problems(WORKSPACE, practices))
                .containsExactly(problem(Code.AUTOMATIC_REVIEWS_OFF, Severity.WARNING, "runs"));

        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        assertThat(stopped.problems(WORKSPACE, practices))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "runs"));

        workspace.getFeatures().setPracticeReviewEventEnabled(true);
        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        workspace.getFeatures().setPracticesEnabled(false);
        assertThat(stopped.problems(WORKSPACE, practices))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "runs"));
    }

    @Test
    void shouldNameThePracticeWithoutAnEventOnlyWhenRequestedReviewsAreOff() {
        var practices = List.of(practice(1, "with-event", REVIEWED), practice(2, "without-event", withoutEvent()));

        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        assertThat(stopped.problems(WORKSPACE, practices))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "without-event"));
        assertThat(stopped.problems(WORKSPACE, List.of(practices.getFirst()))).isEmpty();

        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        assertThat(stopped.problems(WORKSPACE, practices))
                .containsExactly(problem(Code.REVIEWS_OFF, Severity.WARNING, "with-event", "without-event"));

        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        assertThat(stopped.problems(WORKSPACE, practices))
                .containsExactly(problem(Code.AUTOMATIC_REVIEWS_OFF, Severity.WARNING, "with-event"));
        assertThat(stopped.problems(WORKSPACE, List.of(practices.getLast()))).isEmpty();
    }

    @Test
    void shouldNameOnlyThePracticeWhoseDefinitionNoReviewCanUse() {
        var otherKind =
                ReviewTestData.practice(WORKSPACE, 4, "kind-is-gone", REVIEWED, new ItemKind("retired.document"));

        assertThat(stopped.problems(
                        WORKSPACE,
                        List.of(
                                practice(1, "runs", REVIEWED),
                                practice(2, "unknown-event", unofferedEvent()),
                                practice(3, "unknown-source", uncapturableRead()),
                                otherKind)))
                .containsExactly(
                        problem(Code.UNOFFERED_CAPABILITIES, Severity.WARNING, "unknown-event", "kind-is-gone"),
                        problem(Code.UNCAPTURABLE_READS, Severity.WARNING, "unknown-source"));
    }

    @Test
    void shouldLeaveOutAPracticeThatHephaestusDoesNotReview() {
        model(null);

        assertThat(stopped.problems(WORKSPACE, List.of(practice(1, "stopped-by-admin", reviewedByNobody()))))
                .isEmpty();
    }

    @Test
    void shouldCountEachStoppedPracticeAndNameTheFirstTwenty() {
        model(null);
        var practices = LongStream.rangeClosed(1, 21)
                .mapToObj(id -> practice(id, "practice-" + id, REVIEWED))
                .toList();

        assertThat(stopped.problems(WORKSPACE, practices))
                .singleElement()
                .satisfies(problem -> assertThat(problem.evidence())
                        .isEqualTo(new StoppedPracticesEvidenceDTO(
                                21,
                                practices.stream()
                                        .limit(20)
                                        .map(PracticeFacts::slug)
                                        .toList())));
    }

    private void model(@Nullable FrozenModel model) {
        lenient()
                .when(models.models(WORKSPACE, Collections.singletonList(null)))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, model)));
    }

    private static Problem problem(Code code, Severity severity, String... slugs) {
        return new Problem(
                code, severity, new StoppedPracticesEvidenceDTO(slugs.length, List.of(slugs)), "list_practices");
    }

    private static PracticeFacts practice(long id, String slug, PracticeDefinition definition) {
        return ReviewTestData.practice(WORKSPACE, id, slug, definition);
    }

    private static PracticeDefinition withoutEvent() {
        return definition(new ReviewOn(List.of(), Map.of()), REVIEWED.reads(), REVIEWED.reviewedBy());
    }

    private static PracticeDefinition unofferedEvent() {
        return definition(new ReviewOn(List.of("retired"), Map.of()), REVIEWED.reads(), REVIEWED.reviewedBy());
    }

    private static PracticeDefinition uncapturableRead() {
        var sources = Stream.concat(
                        REVIEWED.reads().sources().stream(),
                        Stream.of(new PracticeReadSource(new SourceKind("outline.documents"), ReadNeed.OPTIONAL)))
                .toList();
        return definition(REVIEWED.reviewOn(), new PracticeReads(sources), REVIEWED.reviewedBy());
    }

    private static PracticeDefinition reviewedByNobody() {
        return definition(
                REVIEWED.reviewOn(), REVIEWED.reads(), new ReviewedBy(ReviewedByKind.NOBODY, null, List.of()));
    }

    private static PracticeDefinition definition(ReviewOn reviewOn, PracticeReads reads, ReviewedBy reviewedBy) {
        return new PracticeDefinition(
                REVIEWED.name(),
                reviewOn,
                REVIEWED.appliesWhen(),
                REVIEWED.about(),
                reads,
                reviewedBy,
                REVIEWED.criteria(),
                REVIEWED.script(),
                REVIEWED.commentAtPlace(),
                REVIEWED.guidance());
    }
}
