package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewProducerPinServiceTest {
    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final ReviewProducerPinService pins = new ReviewProducerPinService(mock(ReviewRepository.class), practices);

    @Test
    void shouldWithholdEachPracticeOnce() {
        when(practices.withholdFeedback(anyLong(), any(), eq(Set.of(3L, 5L)), eq("ABOUT_ANOTHER_ROLE")))
                .thenReturn(2);

        assertThatNoException()
                .isThrownBy(() -> pins.withholdAboutAnotherRole(1, UUID.randomUUID(), List.of(3L, 5L, 3L)));
    }

    /** A practice without its review row would keep its feedback open, so the seal fails and admits nothing. */
    @Test
    void shouldFailTheSealWhenAPracticeToWithholdHasNoRow() {
        when(practices.withholdFeedback(anyLong(), any(), eq(Set.of(3L, 5L)), eq("ABOUT_ANOTHER_ROLE")))
                .thenReturn(1);

        assertThatIllegalStateException()
                .isThrownBy(() -> pins.withholdAboutAnotherRole(1, UUID.randomUUID(), List.of(3L, 5L)));
    }
}
