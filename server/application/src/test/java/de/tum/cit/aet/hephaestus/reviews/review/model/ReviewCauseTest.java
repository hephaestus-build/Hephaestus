package de.tum.cit.aet.hephaestus.reviews.review.model;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCause;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCause.Source;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ReviewCauseTest extends BaseUnitTest {
    private static final UUID REVIEW = UUID.randomUUID();
    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID BATCH = UUID.randomUUID();

    static Stream<Arguments> origins() {
        return Stream.of(
                Arguments.of(ReviewOrigin.EVENT, Source.EVENT, EVENT),
                Arguments.of(ReviewOrigin.SCHEDULE, Source.SCHEDULE, BATCH),
                Arguments.of(ReviewOrigin.BACKFILL, Source.SCHEDULE, BATCH),
                Arguments.of(ReviewOrigin.REQUEST, Source.PERSON, REVIEW),
                Arguments.of(ReviewOrigin.TRIAL, Source.PERSON, REVIEW));
    }

    @ParameterizedTest
    @MethodSource("origins")
    void shouldNameTheLinkOfTheReviewAndNeverThePersonWhenNoCauseIsRecorded(
            ReviewOrigin origin, Source source, UUID id) {
        var cause = asked(origin).build().cause();

        assertThat(cause).isEqualTo(new ReviewCause(source, id.toString(), null));
        assertThat(cause.first()).isEqualTo(id.toString());
    }

    @Test
    void shouldNameTheRecordedCauseAndTheFirstOfItsChain() {
        var cause = asked(ReviewOrigin.REQUEST)
                .causeSource(Source.SESSION)
                .causeId("session-1")
                .causeRoot("task-1")
                .build()
                .cause();

        assertThat(cause).isEqualTo(new ReviewCause(Source.SESSION, "session-1", "task-1"));
        assertThat(cause.first()).isEqualTo("task-1");
    }

    private static Review.ReviewBuilder asked(ReviewOrigin origin) {
        return Review.builder()
                .id(REVIEW)
                .origin(origin)
                .requestedById(13L)
                .eventId(origin == ReviewOrigin.EVENT ? EVENT : null)
                .batchId(origin == ReviewOrigin.SCHEDULE || origin == ReviewOrigin.BACKFILL ? BATCH : null);
    }
}
