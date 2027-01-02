package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackClosedBy;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FeedbackClosureTest {

    private static final Instant EARLIER = Instant.parse("2026-05-01T12:00:00Z");
    private static final Instant LATER = Instant.parse("2026-05-02T12:00:00Z");

    @Test
    void shouldStayOpenWhenNothingClosedIt() {
        assertThat(FeedbackClosure.onOwnPage(null, null, null, null)).isNull();
    }

    @Test
    void shouldCloseAtThePracticeChangeWhenItCameBeforeTheAnswer() {
        assertThat(FeedbackClosure.onOwnPage(null, LATER, EARLIER, null))
                .isEqualTo(new FeedbackClosure(EARLIER, FeedbackClosedBy.PRACTICE_CHANGED));
    }

    @Test
    void shouldCloseOnTheOwnPageWhenTheDeveloperDisagreesUnlessSomethingElseClosedItFirst() {
        assertThat(FeedbackClosure.onOwnPage(null, null, null, LATER))
                .isEqualTo(new FeedbackClosure(LATER, FeedbackClosedBy.DISAGREED));
        assertThat(FeedbackClosure.onOwnPage(EARLIER, null, null, LATER))
                .isEqualTo(new FeedbackClosure(EARLIER, FeedbackClosedBy.WORK));
    }

    @Test
    void shouldGiveATieToTheWorkThenTheDeveloperWhenTheyHappenedAtOnce() {
        assertThat(FeedbackClosure.onOwnPage(EARLIER, EARLIER, EARLIER, null))
                .isEqualTo(new FeedbackClosure(EARLIER, FeedbackClosedBy.WORK));
        assertThat(FeedbackClosure.onOwnPage(null, EARLIER, EARLIER, null))
                .isEqualTo(new FeedbackClosure(EARLIER, FeedbackClosedBy.DEVELOPER));
    }
}
