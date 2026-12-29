package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ReviewMethodVerifierTest extends BaseUnitTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final ModelRoute binding = new ModelRoute(
            3L,
            4L,
            UsageFundingSource.INSTANCE,
            DataHandlingTier.IN_HOUSE,
            new ModelTarget(UsageFundingSource.INSTANCE, 1L, 2L, 3L));
    private final ReviewMethodVerifier verifier = new ReviewMethodVerifier(
            models, new PracticeReviewProperties(5, 0.5, 12, 16000, 342_000, Duration.ofMinutes(10)));

    private ReviewMethod persisted() {
        when(models.pin(binding)).thenReturn(new ModelPin("openai-completions", "model", 32000, 16000, null));
        var method = new ReviewMethod(
                1, "a".repeat(64), List.of(new BoundModelSlot("review", ModelKind.CHAT, verifier.freeze(binding))));
        return mapper.readValue(mapper.writeValueAsBytes(method), ReviewMethod.class);
    }

    @Test
    void shouldAcceptUnchangedNumericOptionsAfterTheirJsonRoundTrip() {
        var method = persisted();
        assertThatCode(() -> verifier.requireReviewModel(List.of(assignment(method)), binding))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAnActualOptionChangeAfterItsJsonRoundTrip() {
        var method = persisted();
        when(models.pin(binding)).thenReturn(new ModelPin("openai-completions", "model", 32000, 16001, null));
        assertThatThrownBy(() -> verifier.requireReviewModel(List.of(assignment(method)), binding))
                .isInstanceOf(ReviewJobStateConflictException.class);
    }

    @Test
    void shouldIgnoreAPracticeWithoutAModelAndStillCheckTheOneBesideIt() {
        var method = persisted();
        var assigned = List.of(assignment(new ReviewMethod(1, "c".repeat(64), List.of())), assignment(method));
        assertThatCode(() -> verifier.requireReviewModel(assigned, binding)).doesNotThrowAnyException();

        when(models.pin(binding)).thenReturn(new ModelPin("openai-completions", "other", 32000, 16000, null));
        assertThatThrownBy(() -> verifier.requireReviewModel(assigned, binding))
                .isInstanceOf(ReviewJobStateConflictException.class);
        assertThatCode(() -> verifier.requireReviewModel(assigned.subList(0, 1), binding))
                .doesNotThrowAnyException();
    }

    private static ReviewAssignmentSnapshot assignment(ReviewMethod method) {
        var fixture = RuntimeReviewTestData.assignment(null, null);
        var practice = fixture.practice();
        return new ReviewAssignmentSnapshot(
                fixture.id(),
                fixture.item(),
                fixture.version(),
                fixture.developerId(),
                fixture.practiceSlug(),
                new PinnedPractice(
                        practice.practiceId(),
                        practice.practiceVersionId(),
                        practice.definition(),
                        practice.reviewDigest(),
                        method,
                        practice.level()));
    }
}
