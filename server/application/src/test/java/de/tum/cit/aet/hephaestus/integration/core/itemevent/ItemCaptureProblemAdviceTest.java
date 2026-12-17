package de.tum.cit.aet.hephaestus.integration.core.itemevent;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

class ItemCaptureProblemAdviceTest extends BaseUnitTest {
    private static final Duration RETRY = Duration.ofMinutes(20);

    private final ItemCaptureProblemAdvice advice = new ItemCaptureProblemAdvice(new ItemEventLedgerProperties(
            RETRY,
            Duration.ofDays(7),
            1,
            Duration.ofDays(30),
            Duration.ofMinutes(2),
            Duration.ofMinutes(10),
            Duration.ofMinutes(30),
            Duration.ofMinutes(60)));

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {
                "ITEM_REMOVED",
                "ITEM_NOT_VISIBLE",
                "VERSION_UNAVAILABLE",
                "SOURCE_TOO_LARGE",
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
    void shouldAnswerAConditionThatAnotherAttemptCanPassWith503AndTheLedgersRetryWait(ItemCaptureCode code) {
        var answer = advice.handle(new ItemCaptureException(code, "internal"));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(answer.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1200");
        assertWorkUnreadable(answer.getBody(), MentoringCopy.code("work-unreadable.", code));
    }

    /** ADR 0125 decision 1: staff never read that a consent is not in place, so it answers as work not visible. */
    @Test
    void shouldAnswerAWithheldConsentExactlyAsWorkThatHephaestusMayNotRead() {
        var consent = advice.handle(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "consent"));
        var notVisible = advice.handle(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "connection"));

        assertThat(consent.getStatusCode()).isEqualTo(notVisible.getStatusCode());
        assertThat(consent.getBody()).isEqualTo(notVisible.getBody());
    }

    private static void assertWorkUnreadable(@Nullable ProblemDetail problem, String code) {
        var body = Objects.requireNonNull(problem);
        assertThat(body.getType()).isEqualTo(ProblemType.WORK_UNREADABLE.uri());
        assertThat(body.getProperties()).containsEntry("label", new LabelDTO(code, null, MentoringCopy.text(code)));
        assertThat(body.getDetail()).isEqualTo(MentoringCopy.text(code)).doesNotContain("internal");
    }
}
