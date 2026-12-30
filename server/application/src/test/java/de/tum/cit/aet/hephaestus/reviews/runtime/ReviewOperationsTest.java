package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag("unit")
class ReviewOperationsTest {
    private final RunAuthority authority = mock(RunAuthority.class);
    private final PinnedEvidence evidence = mock(PinnedEvidence.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewOperations operations = new ReviewOperations(
            authority,
            mock(RuntimePackages.class),
            evidence,
            mock(RunOutcomes.class),
            mock(RuntimePayments.class),
            mock(ReviewMemberAiPolicy.class),
            mock(ReviewMethodVerifier.class),
            runs);
    private final JsonNode pin = RuntimeProtocol.object().put("revision", "1");
    private final Review review = Review.builder()
            .workspaceId(5)
            .id(UUID.randomUUID())
            .audience(ReviewAudience.PERSONAL)
            .runtimePin(pin)
            .status(ReviewStatus.COMPLETE)
            .build();
    private final ReviewRun run =
            new ReviewRun(5, review.getId(), RuntimeProtocol.object(), RuntimeProtocol.object(), Instant.EPOCH);

    private JsonNode load(boolean permitted) {
        var locked = new RunAuthority.Locked(review, run, List.of(), Map.of(), Set.of());
        when(authority.held(eq(5L), eq(run.getRunId()), any()))
                .thenAnswer(i -> i.<Function<RunAuthority.Locked, JsonNode>>getArgument(2)
                        .apply(locked));
        when(evidence.permits(locked.binding().access("run", run.getRunId()), review.getId(), run.getRunId(), pin))
                .thenReturn(permitted);
        return operations.invoke(
                locked.binding(),
                "context",
                RuntimeProtocol.object().put("op", "step").put("id", "original"));
    }

    @Test
    void shouldOpenOnlyTheStoredStepReferenceWhenExecutionHasEnded() {
        var event = RuntimeProtocol.object();
        var ref = event.putObject("progress")
                .putObject("detail")
                .put("id", "original")
                .put("digest", "frozen");
        when(runs.step(5, run.getRunId(), "original"))
                .thenReturn(Optional.of(new RunEvent(5, run.getRunId(), 1, "a", event)));
        var response = load(true);
        assertThat(response.path("state").asString()).isEqualTo("available");
        assertThat(response.required("value")).isEqualTo(ref);
    }

    @Test
    void shouldCheckCurrentAuthorityBeforeRevealingWhetherAStoredStepExists() {
        assertThatThrownBy(() -> load(false)).hasMessage("denied");
        verifyNoInteractions(runs);
        assertThat(load(true).path("state").asString()).isEqualTo("unavailable");
    }
}
