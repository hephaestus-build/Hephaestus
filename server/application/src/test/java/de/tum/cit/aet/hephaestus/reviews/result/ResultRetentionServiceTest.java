package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeTrialProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The scheduled pass visits every workspace of the instance, so its choice of workspaces is tested here, and not on the
 * database that other tests share.
 */
class ResultRetentionServiceTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-24T03:00:00Z");

    /** The end of the last feedback in each workspace. No workspace has an expired result, scan or trial. */
    private final Map<Long, Instant> feedback = new HashMap<>();

    @Test
    void shouldPurgeAWorkspaceThatHoldsOnlyExpiredFeedback() {
        feedback.put(7L, NOW.minus(Duration.ofDays(401)));
        feedback.put(8L, NOW.minus(Duration.ofDays(399)));

        retention().purge();

        assertThat(feedback).as("the feedback that is left").containsOnlyKeys(8L);
    }

    private ResultRetentionService retention() {
        var erasure = mock(FeedbackErasure.class);
        when(erasure.workspacesWithExpired(any())).thenAnswer(call -> {
            Instant cutoff = call.getArgument(0);
            return feedback.keySet().stream()
                    .filter(workspace -> expired(workspace, cutoff))
                    .toList();
        });
        doAnswer(call -> {
                    long workspace = call.getArgument(0);
                    Instant cutoff = call.getArgument(1);
                    if (expired(workspace, cutoff)) feedback.remove(workspace);
                    return null;
                })
                .when(erasure)
                .deleteExpired(anyLong(), any());
        return new ResultRetentionService(
                mock(ReviewRepository.class),
                mock(ResultRepository.class),
                erasure,
                mock(ScanReportService.class),
                mock(ScanReportRepository.class),
                new FeedbackRetentionProperties(Duration.ofDays(400)),
                new PracticeTrialProperties(Duration.ofDays(30), 1),
                mock(PlatformTransactionManager.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private boolean expired(long workspace, Instant cutoff) {
        var ended = feedback.get(workspace);
        return ended != null && !ended.isAfter(cutoff);
    }
}
