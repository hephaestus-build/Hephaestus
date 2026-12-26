package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A refused review command is logged by what refused it, never by the refusal's own text. */
@Tag("unit")
class ReviewCommandListenerLoggingTest {

    private static final String CANARY = "private-refusal-canary@example.test";

    @Test
    void shouldLogTheRefusalTypeAndIdsWithoutTheExceptionMessage() {
        ReviewRequestService requests = mock(ReviewRequestService.class);
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new AccessForbiddenException("Refused for " + CANARY));
        List<ILoggingEvent> refusals = logged(requests).stream()
                .filter(event -> event.getMessage().startsWith("Review command refused"))
                .toList();
        assertThat(refusals).hasSize(1);
        ILoggingEvent refusal = refusals.getFirst();
        assertThat(refusal.getFormattedMessage())
                .contains("workspaceId=11")
                .contains("itemId=22")
                .contains(AccessForbiddenException.class.getName())
                .doesNotContain(CANARY);
        assertThat(Arrays.toString(refusal.getArgumentArray())).doesNotContain(CANARY);
        assertThat(refusal.getThrowableProxy()).isNull();
    }

    /** The line names the work, so it must not tell a person's AI choice from a missing model. */
    @Test
    void shouldLogEachAiChoiceAsAMissingModel() {
        ReviewRequestService requests = mock(ReviewRequestService.class);
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(ReviewRequestRejected.modelUnavailable())
                .thenThrow(ReviewPlanner.ownAiChoiceRefusal())
                .thenReturn(new ReviewRequestOutcomeDTO(
                        ReviewRequestStatus.REFUSED, null, ReviewRequestReason.MEMBER_AI_DECLINED));

        var missingModel = lines(requests);

        assertThat(missingModel).hasSize(1);
        assertThat(lines(requests)).isEqualTo(missingModel);
        assertThat(lines(requests)).isEqualTo(missingModel);
    }

    private static List<String> lines(ReviewRequestService requests) {
        return logged(requests).stream()
                .map(event -> event.getLevel() + " " + event.getFormattedMessage())
                .toList();
    }

    private static List<ILoggingEvent> logged(ReviewRequestService requests) {
        ReviewCommandListener listener = new ReviewCommandListener(
                requests,
                mock(ReviewEnded.class),
                mock(ReviewRepository.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)));

        Logger logger = (Logger) LoggerFactory.getLogger(ReviewCommandListener.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            listener.on(new BotCommandReceivedEvent(IntegrationKind.GITHUB, 11L, 22L, 1L, 33L, 44L, null));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return appender.list;
    }
}
