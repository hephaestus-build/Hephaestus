package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPlanner.SelectedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class WorkflowInvocationsTest extends BaseUnitTest {
    private static final long PACKAGE = 50;
    private static final long WRITER = 7;
    private static final PracticeReads READS =
            DefinitionTestFixtures.definition().reads();
    private static final PracticeReads MORE_READS = new PracticeReads(
            READS.contract(),
            List.of(
                    READS.sources().getFirst(),
                    new PracticeReadSource(new SourceKind("scm.linked-work-items"), ReadNeed.OPTIONAL)));

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<Long, PinnedWorkflow> packages = new HashMap<>();

    @Test
    void shouldRunThePracticesOfOnePackageTogether() {
        // The order of the plan does not decide the run.
        assertThat(invocations(practice(2, PACKAGE, true), practice(1, PACKAGE, true)))
                .containsExactly(new WorkflowInvocation(PACKAGE, List.of(1L, 2L)));
    }

    @Test
    void shouldLeaveOutAPracticeThatIsWithheldOrNamesNoPackage() {
        assertThat(invocations(
                        practice(1, PACKAGE, true),
                        practice(2, PACKAGE, true, AboutRole.AUTHOR, WRITER, READS, ReviewWithholdings.CHECKS_PENDING),
                        practice(3, null, true)))
                .containsExactly(new WorkflowInvocation(PACKAGE, List.of(1L)));
        assertThat(invocations(practice(3, null, true))).isEmpty();
    }

    @Test
    void shouldSplitPracticesThatDoNotShareOneReadOfTheWork() {
        assertThat(invocations(
                        practice(1, PACKAGE, true),
                        practice(2, PACKAGE + 1, true),
                        practice(3, PACKAGE, true, AboutRole.MERGER, WRITER, READS, null),
                        practice(4, PACKAGE, true, AboutRole.AUTHOR, WRITER + 1, READS, null),
                        practice(5, PACKAGE, true, AboutRole.AUTHOR, WRITER, MORE_READS, null),
                        practice(6, PACKAGE, true)))
                .containsExactly(
                        new WorkflowInvocation(PACKAGE, List.of(1L, 6L)),
                        new WorkflowInvocation(PACKAGE + 1, List.of(2L)),
                        new WorkflowInvocation(PACKAGE, List.of(3L)),
                        new WorkflowInvocation(PACKAGE, List.of(4L)),
                        new WorkflowInvocation(PACKAGE, List.of(5L)));
    }

    @Test
    void shouldGiveASecondPracticeWithTheSameCheckItsOwnRun() {
        var planned = new SelectedPractice[] {
            practice(1, PACKAGE, true), practice(2, PACKAGE, true), practice(3, PACKAGE, true)
        };
        packages.put(
                planned[1].version().id(),
                Objects.requireNonNull(packages.get(planned[0].version().id())));

        assertThat(invocations(planned))
                .containsExactly(
                        new WorkflowInvocation(PACKAGE, List.of(1L, 3L)), new WorkflowInvocation(PACKAGE, List.of(2L)));
    }

    @Test
    void shouldRunEachPracticeAloneWhenThePackageSaysSo() {
        assertThat(invocations(
                        practice(1, PACKAGE + 1, true), practice(2, PACKAGE, false), practice(3, PACKAGE, false)))
                .containsExactly(
                        new WorkflowInvocation(PACKAGE + 1, List.of(1L)),
                        new WorkflowInvocation(PACKAGE, List.of(2L)),
                        new WorkflowInvocation(PACKAGE, List.of(3L)));
    }

    @Test
    void shouldTakeTheModelPurposesFromThePackageThatTheReviewRuns() {
        assertThat(ReviewPlanner.namedPurposes(null)).containsExactly("review-agent");
        assertThat(ReviewPlanner.namedPurposes(listing())).isEmpty();
        assertThat(ReviewPlanner.namedPurposes(listing("image-reader"))).containsExactly("image-reader");
    }

    @Test
    void shouldKeepTheFileGrantsOfEachScanPracticeSeparate() {
        var file = practice(2, PACKAGE, true);
        var member = new SelectedPractice(
                file.practice(), file.version(), file.models(), PracticeLevel.MEMBER, file.roles(), null);
        assertThat(invocations(practice(1, PACKAGE, true), member))
                .containsExactly(
                        new WorkflowInvocation(PACKAGE, List.of(1L)), new WorkflowInvocation(PACKAGE, List.of(2L)));
    }

    private static PinnedWorkflow listing(String... purposes) {
        return new PinnedWorkflow(
                "verify",
                new PinnedWorkflow.Workflow(
                        PACKAGE, "hand-off", 1, "Hand-off", "d", true, List.of(), Map.of("verify", List.of(purposes))));
    }

    private List<WorkflowInvocation> invocations(SelectedPractice... planned) {
        return ReviewPlanner.invocations(
                List.of(planned),
                packages,
                version -> json.convertValue(version.definition(), PracticeDefinition.class));
    }

    private SelectedPractice practice(long id, @Nullable Long workflowId, boolean runsTogether) {
        return practice(id, workflowId, runsTogether, AboutRole.AUTHOR, WRITER, READS, null);
    }

    private SelectedPractice practice(
            long id,
            @Nullable Long workflowId,
            boolean runsTogether,
            AboutRole about,
            long developerId,
            PracticeReads reads,
            @Nullable String reason) {
        var given = DefinitionTestFixtures.definition();
        var facts = ReviewTestData.practice(
                1,
                id,
                "practice-" + id,
                new PracticeDefinition(
                        given.name(),
                        given.reviewOn(),
                        given.appliesWhen(),
                        about,
                        reads,
                        given.reviewedBy(),
                        given.criteria(),
                        given.script(),
                        given.scan(),
                        given.lineNotes(),
                        given.guidance(),
                        given.questions()));
        if (workflowId != null)
            packages.put(
                    facts.current().id(),
                    new PinnedWorkflow(
                            "key-" + id,
                            new PinnedWorkflow.Workflow(
                                    workflowId, "hand-off", 1, "Hand-off", "d", runsTogether, List.of(), Map.of())));
        return new SelectedPractice(
                facts,
                facts.current(),
                PracticeModels.of(List.of("review-agent")),
                PracticeLevel.ITEM,
                List.of(developerId),
                reason);
    }
}
