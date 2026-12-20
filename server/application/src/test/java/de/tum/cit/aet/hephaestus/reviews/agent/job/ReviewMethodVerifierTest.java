package de.tum.cit.aet.hephaestus.reviews.agent.job;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.reviews.practices.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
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
            models, new PracticeReviewProperties(false, 15, 5, 0.5, 12, 16000, 342_000, Duration.ofMinutes(10)));

    private ReviewMethod persisted() {
        when(models.pin(binding)).thenReturn(new ModelPin("openai-completions", "model", 32000, 16000, null));
        var method = new ReviewMethod(
                1, "a".repeat(64), List.of(new BoundModelSlot("review", ModelKind.CHAT, verifier.freeze(binding))));
        return mapper.readValue(mapper.writeValueAsBytes(method), ReviewMethod.class);
    }

    @Test
    void shouldAcceptUnchangedNumericOptionsAfterTheirJsonRoundTrip() {
        var method = persisted();
        assertThatCode(() -> verifier.require(method, "review", binding)).doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAnActualOptionChangeAfterItsJsonRoundTrip() {
        var method = persisted();
        when(models.pin(binding)).thenReturn(new ModelPin("openai-completions", "model", 32000, 16001, null));
        assertThatThrownBy(() -> verifier.require(method, "review", binding))
                .isInstanceOf(ReviewJobStateConflictException.class);
    }
}
