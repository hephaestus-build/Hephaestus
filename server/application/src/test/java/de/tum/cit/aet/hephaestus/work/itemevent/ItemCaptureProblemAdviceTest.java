package de.tum.cit.aet.hephaestus.work.itemevent;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

class ItemCaptureProblemAdviceTest extends BaseUnitTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ItemCaptureProblemAdvice advice = new ItemCaptureProblemAdvice(meters);

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {
                "ITEM_REMOVED",
                "ITEM_NOT_VISIBLE",
                "VERSION_UNAVAILABLE",
                "SOURCE_TOO_LARGE",
                "UNREADABLE_FILE_KIND",
                "OCCASION_EVIDENCE_UNAVAILABLE"
            })
    void shouldAnswerALastingConditionWith422AndItsCaptureCode(ItemCaptureCode code) {
        var answer = advice.handle(new ItemCaptureException(code, "internal: repository 42 of installation 7"));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(answer.getHeaders().containsHeader(HttpHeaders.RETRY_AFTER)).isFalse();
        assertWorkUnreadable(answer.getBody(), MentoringCopy.code("work-unreadable.", code));
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"SOURCE_NOT_READY", "CAPTURE_FAILED", "CHECKOUT_UNVERIFIED"})
    void shouldAnswerAConditionThatAnotherAttemptCanPassWith503AndNoInventedWait(ItemCaptureCode code) {
        var answer = advice.handle(new ItemCaptureException(code, "internal"));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(answer.getHeaders().containsHeader(HttpHeaders.RETRY_AFTER)).isFalse();
        assertWorkUnreadable(answer.getBody(), MentoringCopy.code("work-unreadable.", code));
    }

    /** An operator finds what failed: the 503's log line keeps the exception and its cause, the answer never does. */
    @Test
    void shouldLogTheCauseOfAFailureThatAnotherAttemptMayPass() {
        var logger = (Logger) LoggerFactory.getLogger(ItemCaptureProblemAdvice.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var cause = new IllegalStateException("git fetch failed");
            advice.handle(new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "collection failed", cause));
            advice.handle(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "removed"));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).hasSize(2);
        var retryable = appender.list.getFirst();
        assertThat(retryable.getLevel()).isEqualTo(Level.WARN);
        assertThat(Objects.requireNonNull(retryable.getThrowableProxy())
                        .getCause()
                        .getMessage())
                .isEqualTo("git fetch failed");
        assertThat(appender.list.get(1).getLevel()).isEqualTo(Level.INFO);
        assertThat(appender.list.get(1).getThrowableProxy()).isNull();
    }

    /**
     * Each site that refuses with ITEM_REMOVED, by its own message: a deleted document or pull request, an item that is
     * gone, a file missing at the pinned commit, and a submitted version that ended or is malformed. The answer is one
     * sentence that is true for every cause, so it never says that the work was removed when it was not.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Document was removed",
                "Reviewed pull request is unavailable",
                "SCM item is unavailable",
                "Assigned file is unavailable at the pinned commit",
                "The submitted version is not available"
            })
    void shouldAnswerEveryItemRemovedSiteWithASentenceThatIsTrueForItsCause(String site) {
        var answer = advice.handle(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, site));

        var detail = Objects.requireNonNull(answer.getBody()).getDetail();
        assertThat(detail)
                .isEqualTo(MentoringCopy.text("work-unreadable.item-removed"))
                .isEqualTo(
                        "Hephaestus cannot read this work, because the work or the version to read is not available.")
                .doesNotContain("removed")
                .doesNotContain(site);
    }

    /**
     * An invalid record that Hephaestus stored itself answers 500 with only "could not read". The operator reads an error
     * with the record's id and a count, never the cause's message, which can quote the record.
     */
    @Test
    void shouldAnswerAnInvalidStoredRecordWith500AndTellTheOperatorWithoutItsContent() {
        var logger = (Logger) LoggerFactory.getLogger(ItemCaptureProblemAdvice.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        ResponseEntity<ProblemDetail> answer;
        try {
            var cause = new IllegalArgumentException("Unexpected character: 'private words of the work'");
            answer = advice.handle(new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID,
                    "Retained occasion evidence is unreadable: eventId=9",
                    cause));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(answer.getHeaders().containsHeader(HttpHeaders.RETRY_AFTER)).isFalse();
        var code = MentoringCopy.code("work-unreadable.", ItemCaptureCode.STORED_RECORD_INVALID);
        assertWorkUnreadable(answer.getBody(), code);
        assertThat(MentoringCopy.text(code))
                .isEqualTo(
                        "Hephaestus cannot read this work, because its saved record of the work is not valid. Another attempt does not help.");
        var line = appender.list.getFirst();
        assertThat(line.getLevel()).isEqualTo(Level.ERROR);
        assertThat(line.getThrowableProxy()).isNull();
        assertThat(line.getKeyValuePairs())
                .anySatisfy(
                        pair -> assertThat(pair.value).isEqualTo("Retained occasion evidence is unreadable: eventId=9"))
                .noneSatisfy(pair -> assertThat(String.valueOf(pair.value)).contains("private words"));
        assertThat(meters.get(CoreMetrics.PRACTICE_REVIEW_REFUSED)
                        .tag("phase", "submission")
                        .tag("reason", "STORED_RECORD_INVALID")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }

    /** ADR 0125 decision 1: staff never read that a consent is not in place, so it answers as work not visible. */
    @Test
    void shouldAnswerAndLogAWithheldConsentExactlyAsWorkThatHephaestusMayNotRead() {
        var logger = (Logger) LoggerFactory.getLogger(ItemCaptureProblemAdvice.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var consent = advice.handle(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "consent"));
            var notVisible = advice.handle(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "connection"));

            assertThat(consent.getStatusCode()).isEqualTo(notVisible.getStatusCode());
            assertThat(consent.getBody()).isEqualTo(notVisible.getBody());
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).hasSize(2);
        var line = appender.list.getFirst();
        assertThat(line.getKeyValuePairs()).isEqualTo(appender.list.get(1).getKeyValuePairs());
        assertThat(line.getFormattedMessage()).isEqualTo(appender.list.get(1).getFormattedMessage());
        assertThat(line.getThrowableProxy()).isNull();
    }

    private static void assertWorkUnreadable(@Nullable ProblemDetail problem, String code) {
        var body = Objects.requireNonNull(problem);
        assertThat(body.getType()).isEqualTo(ProblemType.WORK_UNREADABLE.uri());
        assertThat(body.getProperties()).containsEntry("label", new LabelDTO(code, null, MentoringCopy.text(code)));
        assertThat(body.getDetail()).isEqualTo(MentoringCopy.text(code)).doesNotContain("internal");
    }
}
