package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackRetentionSweeper;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class LlmUsageRetentionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private LlmUsageEventRepository repository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ReviewIntegrationData reviews;

    @Autowired
    private ResultRetentionService resultRetention;

    @Autowired
    private FeedbackRetentionProperties feedbackRetention;

    @Autowired
    private SlackRetentionSweeper slackRetention;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void deletesOnlyEventsBeforeTheCutoffAcrossWorkspaces() {
        Instant cutoff = Instant.parse("2026-01-01T00:00:00Z");
        Workspace first = workspace("usage-retention-first");
        Workspace second = workspace("usage-retention-second");
        LlmUsageEvent expiredFirst = event(first, cutoff.minusSeconds(1));
        LlmUsageEvent atCutoff = event(first, cutoff);
        LlmUsageEvent afterCutoff = event(first, cutoff.plusSeconds(1));
        LlmUsageEvent expiredSecond = event(second, cutoff.minusSeconds(1));
        repository.saveAllAndFlush(List.of(expiredFirst, atCutoff, afterCutoff, expiredSecond));

        assertThat(deleteExpired(cutoff, 500)).isEqualTo(2);

        assertThat(repository.findAllById(List.of(expiredFirst.getId(), expiredSecond.getId())))
                .isEmpty();
        assertThat(repository.findAllById(List.of(atCutoff.getId(), afterCutoff.getId())))
                .extracting(LlmUsageEvent::getId)
                .containsExactlyInAnyOrder(atCutoff.getId(), afterCutoff.getId());
    }

    @Test
    void keepsOnlyCurrentMonthInstanceCallsWhenTheCutoffFallsWithinTheMonth() {
        Instant start =
                LlmBudgetService.MonthWindow.of(YearMonth.now(ZoneOffset.UTC)).from();
        var previous = event(null, start.minusSeconds(1));
        var current = event(null, start);
        var workspaceCall = event(workspace("usage-retention-installation"), start);
        repository.saveAllAndFlush(List.of(previous, current, workspaceCall));

        deleteExpired(start.plusSeconds(1), 500);

        assertThat(repository.findAllById(List.of(previous.getId(), current.getId(), workspaceCall.getId())))
                .extracting(LlmUsageEvent::getId)
                .containsExactly(current.getId());
    }

    @Test
    void deletesNoMoreThanOneBatchPerCall() {
        Instant cutoff = Instant.parse("2026-01-01T00:00:00Z");
        Workspace workspace = workspace("usage-retention-batched");
        LlmUsageEvent first = event(workspace, cutoff.minusSeconds(2));
        LlmUsageEvent second = event(workspace, cutoff.minusSeconds(1));
        repository.saveAllAndFlush(List.of(first, second));

        assertThat(deleteExpired(cutoff, 1)).isEqualTo(1);

        assertThat(repository.findAllById(List.of(first.getId(), second.getId())))
                .hasSize(1);
    }

    /** The scheduled run itself. Other tests give the retention only the workspaces that they work in. */
    @Test
    void shouldDeleteTheOldResultsOfEveryWorkspaceWhenTheScheduledRunIsDue() {
        Instant old = Instant.now().minus(feedbackRetention.feedbackRetention()).minus(Duration.ofDays(1));
        Scenario first = reviews.scenario();
        Scenario second = reviews.inAnotherWorkspace(first);
        result(first, old);
        result(second, old);
        UUID youngInFirst = result(first, old.plus(Duration.ofDays(2)));
        UUID youngInSecond = result(second, old.plus(Duration.ofDays(2)));
        ScheduledLocks.free(jdbc, ResultRetentionService.class, "purge");

        resultRetention.purge();

        assertThat(resultsOf(first)).containsExactly(youngInFirst);
        assertThat(resultsOf(second)).containsExactly(youngInSecond);
    }

    /** The scheduled run itself, as for the results. */
    @Test
    void shouldDeleteTheOldSlackMessagesOfEveryWorkspaceWhenTheScheduledRunIsDue() {
        Instant now = Instant.now();
        Instant old = now.minus(Duration.ofDays(SlackRetentionSweeper.MAX_RETENTION_DAYS + 1));
        long first = workspace("slack-retention-first").getId();
        long second = workspace("slack-retention-second").getId();
        slackMessage(first, old);
        slackMessage(second, old);
        String youngInFirst = slackMessage(first, now);
        String youngInSecond = slackMessage(second, now);
        ScheduledLocks.free(jdbc, SlackRetentionSweeper.class, "sweep");

        slackRetention.sweep();

        assertThat(slackMessagesOf(first)).containsExactly(youngInFirst);
        assertThat(slackMessagesOf(second)).containsExactly(youngInSecond);
    }

    private UUID result(Scenario scenario, Instant recordedAt) {
        // The database rounds a time to microseconds, so a result would else end before its stored start.
        Instant at = recordedAt.truncatedTo(ChronoUnit.MICROS);
        var result = reviews.result(scenario, ResultOutcome.NOT_MET, at, at);
        reviews.end(result, at);
        return result.getId();
    }

    private List<UUID> resultsOf(Scenario scenario) {
        return jdbc.query(
                "SELECT id FROM result WHERE workspace_id = ?",
                (row, _) -> row.getObject("id", UUID.class),
                scenario.workspace().getId());
    }

    /** A message that is a thread of its own. */
    private String slackMessage(long workspaceId, Instant sentAt) {
        var slack = new SlackThreadTestSupport(jdbc);
        String ts = SlackTs.ofInstant(sentAt);
        slack.seedThread(workspaceId, "C1", ts, ts, 1, "{}");
        slack.seedMessage(workspaceId, "T" + Unique.id(), "C1", ts, null, "A message");
        return ts;
    }

    private List<String> slackMessagesOf(long workspaceId) {
        return jdbc.query(
                "SELECT slack_ts FROM slack_message WHERE workspace_id = ?",
                (row, _) -> row.getString("slack_ts"),
                workspaceId);
    }

    private int deleteExpired(Instant cutoff, int batchSize) {
        Integer deleted = transactionTemplate.execute(status -> repository.deleteExpired(cutoff, batchSize));
        return deleted != null ? deleted : 0;
    }

    private Workspace workspace(String slug) {
        User owner = persistUser(slug + "-owner");
        return createWorkspace(slug, "Usage retention", slug + "-org", AccountType.ORG, owner);
    }

    private LlmUsageEvent event(@Nullable Workspace workspace, Instant occurredAt) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setSourceId(UUID.randomUUID());
        if (workspace == null) {
            event.setJobType("MODEL_CAPABILITY_PROBE");
            event.setSourceType(UsageSourceType.PROBE);
            event.setSettleAfter(occurredAt.plusSeconds(60));
        } else {
            event.setWorkspaceId(workspace.getId());
            event.setJobType("PRACTICE_REVIEW");
            event.setSourceType(UsageSourceType.REVIEW_JOB);
        }
        event.setOccurredAt(occurredAt);
        event.setStartedAt(event.getOccurredAt());
        return event;
    }
}
