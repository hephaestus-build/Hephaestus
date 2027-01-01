package de.tum.cit.aet.hephaestus.reviews.runs.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class ReviewStepsServiceTest extends BaseUnitTest {
    private final UUID id = UUID.randomUUID();
    private final UUID call = UUID.randomUUID();
    private final Review review = mock(Review.class);
    private final RunHistory history = mock(RunHistory.class);
    private final WorkReadAccess access = mock(WorkReadAccess.class);
    private final OpenWork work = mock(OpenWork.class);
    private final ReviewSummaryQueryService reviews = mock(ReviewSummaryQueryService.class);
    private final ReviewStepsService service = new ReviewStepsService(history, reviews, access, work);

    @BeforeEach
    void signIn() {
        when(reviews.requireForTrialReader(1L, id, 2L)).thenReturn(review);
        // Not every reader gets this far. The answers stay, so that a missing refusal shows the calls.
        lenient().when(history.calls(any(), eq(id))).thenReturn(List.of(mock(ReviewCallDTO.class)));
        lenient().when(history.call(any(), eq(id), eq(call))).thenReturn(Optional.of(mock(ReviewCallDetailDTO.class)));
        var token = Jwt.withTokenValue("test")
                .header("alg", "ES256")
                .subject("2")
                .jti(UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    /** The time of the answer and a read that fails would also say that there are calls. */
    @Test
    void shouldNotReadTheCallsOfAPersonalReview() {
        when(review.getAudience()).thenReturn(ReviewAudience.PERSONAL);

        assertHidden();
    }

    /** The work of a trial can link issues that a reader of the work cannot open. Being an admin does not count. */
    @ParameterizedTest
    @CsvSource({"false, true", "true, false", "true, true"})
    void shouldShowTheCallsOfATrialOnlyToAReaderWhoMayOpenItsWork(boolean quotes, boolean opens) {
        lenient().when(review.getAudience()).thenReturn(ReviewAudience.OPERATIONAL);
        when(review.getOrigin()).thenReturn(ReviewOrigin.TRIAL);
        lenient().when(review.getItemId()).thenReturn(3L);
        when(access.permitsTrialQuotes(review, 2L)).thenReturn(quotes);
        lenient().when(work.opens(eq(1L), any(), eq(3L))).thenReturn(opens);

        if (!quotes || !opens) {
            assertHidden();
            return;
        }
        assertThat(service.ofReview(1L, id, 2L).calls()).hasSize(1);
        assertThat(service.one(1L, id, call, 2L)).isNotNull();
    }

    private void assertHidden() {
        assertThat(service.ofReview(1L, id, 2L))
                .isEqualTo(new ReviewCallsDTO(id, ReviewContentState.HIDDEN, List.of(), List.of()));
        assertThatThrownBy(() -> service.one(1L, id, call, 2L)).isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(history);
    }
}
