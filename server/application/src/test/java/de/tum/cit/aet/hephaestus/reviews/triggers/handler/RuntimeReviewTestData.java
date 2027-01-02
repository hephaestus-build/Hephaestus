package de.tum.cit.aet.hephaestus.reviews.triggers.handler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

public final class RuntimeReviewTestData {
    public static final UUID REVIEW = UUID.fromString("10000000-0000-4000-8000-000000000001");
    public static final ItemRef ITEM = new ItemRef(1, 2, new ItemKind("outline.document"), null);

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
                        DefinitionTestFixtures.withCommentAtPlace(
                                DefinitionTestFixtures.withReviewOn(
                                        DefinitionTestFixtures.definition(
                                                new ItemKind("outline.document"),
                                                "Clear names",
                                                "Use clear names.",
                                                script),
                                        new ReviewOn(List.of(), Map.of())),
                                true),
                        developer == null ? null : AboutRole.AUTHOR),
                "a".repeat(64),
                method);
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(REVIEW, 31, 2),
                ITEM,
                new ItemVersion("docs:one", null),
                developer == null ? List.of() : List.of(developer),
                "clear-names",
                practice);
    }

    public static ReviewSnapshot review(ReviewKind kind, ReviewAssignmentSnapshot assignment) {
        return new ReviewSnapshot(
                REVIEW, 1, ITEM, kind, assignment.version(), ReviewOrigin.REQUEST, 1, List.of(assignment.practice()));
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
}
