package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WorkflowInputsTest extends BaseUnitTest {
    private static final long ALONE = 60;
    private static final long TOGETHER = 50;
    private static final UUID JOB = UUID.fromString("20000000-0000-4000-8000-000000000001");
    private static final List<WorkflowInvocation> STORED = List.of(
            new WorkflowInvocation(ALONE, List.of(1L)),
            new WorkflowInvocation(TOGETHER, List.of(2L, 3L)),
            new WorkflowInvocation(ALONE, List.of(4L)));

    private final JsonMapper mapper = new JsonMapper();
    private final PracticeWorkflows workflows = mock(PracticeWorkflows.class);

    @BeforeEach
    void packages() {
        when(workflows.pinned(anyLong(), any()))
                .thenReturn(Map.of(
                        101L, pinned(ALONE, "alone"),
                        102L, pinned(TOGETHER, "names-issue"),
                        103L, pinned(TOGETHER, "verify"),
                        104L, pinned(ALONE, "alone")));
        when(workflows.files(1, ALONE)).thenReturn(Map.of("workflow.ts", "alone"));
        when(workflows.files(1, TOGETHER)).thenReturn(Map.of("workflow.ts", "together", "prompts/check.md", "Check."));
    }

    @Test
    void shouldStageEachRunWithItsFilesAndWhatTheHostNeeds() {
        var staged = stage(JOB, STORED, 1, 2, 3, 4);

        assertThat(staged)
                .containsOnlyKeys(
                        "inputs/workflows/0/workflow.ts",
                        "inputs/workflows/0/run.json",
                        "inputs/workflows/1/workflow.ts",
                        "inputs/workflows/1/prompts/check.md",
                        "inputs/workflows/1/run.json",
                        "inputs/workflows/2/workflow.ts",
                        "inputs/workflows/2/run.json");
        assertThat(new String(staged.get("inputs/workflows/1/workflow.ts"), StandardCharsets.UTF_8))
                .isEqualTo("together");
        var run = run(staged, 1);
        assertThat(run.path("packageKey").asString()).isEqualTo("package-50");
        assertThat(run.path("packageDigest").asString()).isEqualTo("digest-50");
        assertThat(run.path("steps").toString()).isEqualTo("[\"read-linked-issue\"]");
        assertThat(run.path("assignments"))
                .extracting(open -> open.path("practice").asString() + "="
                        + open.path("slug").asString())
                .containsExactly("names-issue=practice-2", "verify=practice-3");
        assertThat(run.path("assignments"))
                .extracting(open -> open.path("key").asString())
                .allMatch(key -> key.matches("[0-9a-f]{32}"))
                .doesNotHaveDuplicates();
        // Two runs of one package differ in their practices only.
        assertThat(run(staged, 0).path("identity")).isNotEqualTo(run(staged, 2).path("identity"));
        verify(workflows, times(1)).files(1, ALONE);
    }

    @Test
    void shouldKeepThePlaceTheIdentityAndTheKeysWhenAnotherAttemptHasFewerOpenPractices() {
        var first = run(stage(JOB, STORED, 1, 2, 3), 1);
        var staged = stage(JOB, STORED, 3);

        assertThat(staged.keySet()).allMatch(path -> path.startsWith("inputs/workflows/1/"));
        var second = run(staged, 1);
        assertThat(second.path("identity")).isEqualTo(first.path("identity"));
        assertThat(second.path("assignments"))
                .containsExactly(first.path("assignments").get(1));
        assertThat(run(stage(UUID.randomUUID(), STORED, 3), 1)
                        .path("assignments")
                        .get(0)
                        .path("key"))
                .isNotEqualTo(second.path("assignments").get(0).path("key"));
    }

    @Test
    void shouldRefuseTheStartWhenThePackageIsGoneOrIsAnotherOne() {
        assertThatThrownBy(() -> stage(JOB, List.of(new WorkflowInvocation(ALONE, List.of(2L))), 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not name");
        when(workflows.files(1, TOGETHER)).thenReturn(Map.of());
        assertThatThrownBy(() -> stage(JOB, STORED, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unavailable");
    }

    @Test
    void shouldStageNothingForAReviewWithoutAPackage() {
        var unused = mock(PracticeWorkflows.class);
        var staged = new LinkedHashMap<String, byte[]>();
        new WorkflowInputs(unused, mapper).stage(staged, JOB, review(List.of()), List.of(assignment(1)));
        assertThat(staged).isEmpty();
        verifyNoInteractions(unused);
    }

    @Test
    void shouldStageTheRunBesideTheInputsOfItsPractice() {
        var staged = new LinkedHashMap<String, byte[]>();
        new ReadyPracticeInputs(
                        new PracticeCatalogInjector(mapper),
                        new PracticeScriptInputs(mapper),
                        new WorkflowInputs(workflows, mapper))
                .stage(
                        staged,
                        JOB,
                        review(STORED),
                        List.of(assignment(3)),
                        Map.of(),
                        mapper.createObjectNode(),
                        Instant.EPOCH);
        assertThat(staged)
                .containsKeys(
                        "inputs/practices/practice-3.md",
                        "work/practice-scripts/practices/practice-3.inputs.json",
                        "inputs/workflows/1/run.json");
    }

    private Map<String, byte[]> stage(UUID job, List<WorkflowInvocation> stored, long... open) {
        var staged = new LinkedHashMap<String, byte[]>();
        var ready = Arrays.stream(open).mapToObj(WorkflowInputsTest::assignment).toList();
        new WorkflowInputs(workflows, mapper).stage(staged, job, review(stored), ready);
        return staged;
    }

    private JsonNode run(Map<String, byte[]> staged, int place) {
        return mapper.readTree(staged.get("inputs/workflows/" + place + "/run.json"));
    }

    private static PinnedWorkflow pinned(long id, String practiceKey) {
        return new PinnedWorkflow(
                practiceKey,
                new PinnedWorkflow.Workflow(
                        id,
                        "package-" + id,
                        1,
                        "Hand-off",
                        "digest-" + id,
                        id == TOGETHER,
                        List.of(new PinnedWorkflow.Step("read-linked-issue", "Reading the linked issue")),
                        Map.of()));
    }

    private static ReviewSnapshot review(List<WorkflowInvocation> stored) {
        var item = RuntimeReviewTestData.ITEM;
        return new ReviewSnapshot(
                RuntimeReviewTestData.REVIEW,
                item.workspaceId(),
                item,
                ReviewKind.ITEM,
                null,
                ReviewOrigin.REQUEST,
                1,
                List.of(),
                stored,
                null,
                null);
    }

    private static ReviewAssignmentSnapshot assignment(long practiceId) {
        var given = RuntimeReviewTestData.assignment(5L, null);
        var practice = given.practice();
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(
                        RuntimeReviewTestData.REVIEW, practiceId, given.item().itemId()),
                given.item(),
                given.version(),
                given.developerId(),
                "practice-" + practiceId,
                new PinnedPractice(
                        practiceId,
                        100 + practiceId,
                        practice.definition(),
                        practice.reviewDigest(),
                        practice.method(),
                        practice.level()));
    }
}
