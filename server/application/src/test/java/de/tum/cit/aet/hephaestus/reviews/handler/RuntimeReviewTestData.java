package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

public final class RuntimeReviewTestData {
    public static final UUID REVIEW = UUID.fromString("10000000-0000-4000-8000-000000000001");
    public static final ItemRef ITEM = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);

    private RuntimeReviewTestData() {}

    public static ReviewAssignmentSnapshot assignment(@Nullable Long developer, @Nullable String script) {
        return assignment(
                developer,
                script,
                new ReviewMethod(1, "b".repeat(64), List.of(new BoundModelSlot("review", ModelKind.CHAT, null))));
    }

    public static ReviewAssignmentSnapshot assignment(
            @Nullable Long developer, @Nullable String script, ReviewMethod method) {
        var practice = new PinnedPractice(
                31,
                32,
                DefinitionTestFixtures.withAbout(
                        DefinitionTestFixtures.withLineNotes(
                                DefinitionTestFixtures.withReviewOn(
                                        DefinitionTestFixtures.definition(
                                                new ItemKind("docs.document"),
                                                "Clear names",
                                                "Use clear names.",
                                                script),
                                        new ReviewOn(List.of(), Map.of())),
                                true),
                        developer == null ? null : AboutRole.AUTHOR),
                "a".repeat(64),
                method,
                PracticeLevel.ITEM);
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(REVIEW, 31, 2),
                ITEM,
                new ItemVersion("docs:one", null),
                developer,
                "clear-names",
                practice);
    }

    /** {@code assignment} with {@code questions} on its pinned practice, whose criteria read "Use clear names.". */
    public static ReviewAssignmentSnapshot asking(
            ReviewAssignmentSnapshot assignment, List<PracticeQuestion> questions) {
        var p = assignment.practice();
        return new ReviewAssignmentSnapshot(
                assignment.id(),
                assignment.item(),
                assignment.version(),
                assignment.developerId(),
                assignment.practiceSlug(),
                new PinnedPractice(
                        p.practiceId(),
                        p.practiceVersionId(),
                        DefinitionTestFixtures.withQuestions(p.definition(), questions),
                        p.reviewDigest(),
                        p.method(),
                        p.level()));
    }

    /** {@code assignment} with its practice at {@code level}: a file of a scan, or the item itself. */
    public static ReviewAssignmentSnapshot atLevel(ReviewAssignmentSnapshot assignment, PracticeLevel level) {
        var p = assignment.practice();
        return new ReviewAssignmentSnapshot(
                assignment.id(),
                assignment.item(),
                assignment.version(),
                assignment.developerId(),
                assignment.practiceSlug(),
                new PinnedPractice(
                        p.practiceId(), p.practiceVersionId(), p.definition(), p.reviewDigest(), p.method(), level));
    }

    public static ReviewSnapshot review(ReviewKind kind, ReviewAssignmentSnapshot assignment) {
        return new ReviewSnapshot(
                REVIEW, 1, ITEM, kind, assignment.version(), ReviewOrigin.REQUEST, 1, List.of(assignment.practice()));
    }

    /** {@code review} whose stored runs of workflow packages are {@code runs}. */
    public static ReviewSnapshot packaged(ReviewSnapshot review, WorkflowInvocation... runs) {
        return new ReviewSnapshot(
                review.id(),
                review.workspaceId(),
                review.item(),
                review.kind(),
                review.version(),
                review.origin(),
                review.rolloutRevision(),
                review.practices(),
                List.of(runs),
                review.eventId(),
                review.evidenceExpiresAt());
    }

    /** AI Models' answer for a run whose attempts may work for {@code timeoutSeconds}. */
    static RunModelAdmission models(int timeoutSeconds) {
        var models = mock(RunModelAdmission.class);
        when(models.read(any()))
                .thenReturn(new FrozenRunModel(
                        new JsonMapper().createObjectNode(),
                        ModelTarget.NONE,
                        null,
                        "openai-completions",
                        "model",
                        null,
                        null,
                        null,
                        false,
                        timeoutSeconds));
        return models;
    }

    /** A job that its first attempt took. */
    public static ReviewJob job() {
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setReviewId(REVIEW);
        job.setWorkspaceId(1);
        job.setRunId(UUID.randomUUID());
        job.setInput(new ReviewJobInput(2, List.of(new ReviewAssignmentId(REVIEW, 31, 2))));
        // As a claim that asked the model pool leaves it.
        job.setConfigSnapshot(new JsonMapper().createObjectNode().put("reviewSessionLimit", 1));
        job.prePersist();
        return RuntimeJobTestData.attempt(job, 0);
    }
}
