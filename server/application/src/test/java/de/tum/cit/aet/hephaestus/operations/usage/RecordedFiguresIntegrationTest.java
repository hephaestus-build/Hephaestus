package de.tum.cit.aet.hephaestus.operations.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.operations.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.operations.settings.spi.UsagePeriod;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.CopiedRows;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The counts and the published figures of two past half-years are those of commit 2e4546483b1, when Reviews counted all
 * figures in one statement.
 */
class RecordedFiguresIntegrationTest extends BaseIntegrationTest {
    private static final UsagePeriod PERIOD = new UsagePeriod(LocalDate.of(2013, 4, 1));
    private static final String DURING = "2013-06-01T10:00:00Z";
    private static final String LAST_INSTANT = "2013-09-30T23:59:59.999999Z";
    private static final String NEXT_PERIOD = "2013-10-01T00:00:00Z";
    private static final long FIRST_ID = 9_200_000_000L;
    private static final long EVERYWHERE = FIRST_ID + 999;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private UsageReleaseStore releases;

    @Autowired
    private Reviews reviews;

    @Autowired
    private MentorFigures mentor;

    @Autowired
    private PublicUsagePolicy policy;

    @Autowired
    private TransactionTemplate transactions;

    private int number;

    private List<UsageCount> counts() {
        return new UsageReleaser(releases, reviews, mentor, policy).counts(PERIOD, PERIOD.next());
    }

    @Test
    void shouldCountAndPublishTheRecordedFigures() throws IOException {
        String figures = Objects.requireNonNull(transactions.execute(status -> {
            status.setRollbackOnly();
            history();
            return text(counts());
        }));

        Files.createDirectories(Path.of("build/before"));
        Files.writeString(Path.of("build/before/public-figures.txt"), figures);
        assertThat(figures)
                .isEqualTo(
                        new ClassPathResource("before/public-figures.txt").getContentAsString(StandardCharsets.UTF_8));
    }

    private static String text(List<UsageCount> counts) {
        var raw = counts.stream()
                .map(count -> "%s %s workspaces=%d total=%d largest=%d"
                        .formatted(count.period(), count.figure(), count.workspaces(), count.total(), count.largest()))
                .sorted();
        var published = counts.stream()
                .collect(Collectors.groupingBy(UsageCount::period, TreeMap::new, Collectors.toList()))
                .entrySet()
                .stream()
                .map(period -> period.getKey() + " "
                        + UsageDisclosure.disclose(period.getValue()).toJson());
        return Stream.concat(raw, published).collect(Collectors.joining("\n", "", "\n"));
    }

    /** Seven workspaces of different size, one person in all of them, and records that count nowhere. */
    private void history() {
        var seeded = data.scenario();
        Result result = data.result(seeded, ResultOutcome.NOT_MET, Instant.parse(DURING));
        UUID feedback =
                new TeamReviewRows(jdbc).feedback(result.getReviewId(), result, "ON_WORK", "DELIVERED", null, true);
        // The seeded review itself is outside the two half-years.
        var rows = new CopiedRows(jdbc);
        jdbc.sql("UPDATE review SET created_at = '2012-01-01' WHERE id = ?")
                .param(result.getReviewId())
                .update();
        jdbc.sql("UPDATE result SET recorded_at = '2012-01-01' WHERE id = ?")
                .param(result.getId())
                .update();
        jdbc.sql("UPDATE feedback SET delivered_at = '2012-01-01' WHERE id = ?")
                .param(feedback)
                .update();
        jdbc.sql("UPDATE review_item SET state = 'JUDGED', reason = NULL, result_id = ? WHERE review_id = ?")
                .param(result.getId())
                .param(result.getReviewId())
                .update();

        for (int workspace = 1; workspace <= 7; workspace++) {
            long id = FIRST_ID + workspace;
            rows.copy(
                    "practice",
                    Map.of("id", Objects.requireNonNull(seeded.practice().getId())),
                    Map.of("id", id, "workspace_id", id));
            for (int n = 0; n < 3 + workspace; n++) {
                long person = n == 0 ? EVERYWHERE : FIRST_ID + 1_000L * workspace + n;
                record(rows, result, feedback, id, person, DURING, "ITEM", "PERSONAL", "DELIVERED");
            }
            record(rows, result, feedback, id, EVERYWHERE, LAST_INSTANT, "SCAN", "PERSONAL", "DELIVERED");
            record(rows, result, feedback, id, EVERYWHERE, DURING, "TRIAL", "PERSONAL", "DELIVERED");
            record(rows, result, feedback, id, EVERYWHERE, DURING, "ITEM", "TEAM", "DELIVERED");
            record(rows, result, feedback, id, EVERYWHERE, DURING, "ITEM", "PERSONAL", "WITHHELD");
        }
        record(rows, result, feedback, FIRST_ID + 1, EVERYWHERE, NEXT_PERIOD, "ITEM", "PERSONAL", "DELIVERED");
    }

    /** One review of one item, with its result and its feedback, all at {@code at}. */
    private void record(
            CopiedRows rows,
            Result seeded,
            UUID seededFeedback,
            long workspace,
            long person,
            String at,
            String kind,
            String audience,
            String state) {
        number++;
        var review = new UUID(21, number);
        var result = new UUID(23, number);
        long item = FIRST_ID + 100_000 + number;
        var changed = new HashMap<String, @Nullable Object>();
        changed.put("id", review);
        changed.put("workspace_id", workspace);
        changed.put("item_id", item);
        changed.put("created_at", at);
        changed.put("kind", kind);
        changed.put("origin", kind.equals("TRIAL") ? "TRIAL" : "REQUEST");
        changed.put("budget_usd", 1);
        changed.put("version_kind", kind.equals("SCAN") ? "REPOSITORY_COMMIT" : "ITEM_REVISION");
        changed.put("audience", audience);
        changed.put("audience_team_id", audience.equals("TEAM") ? new UUID(9, 9) : null);
        rows.copy("review", Map.of("id", seeded.getReviewId()), changed);
        rows.copy(
                "review_practice",
                Map.of("review_id", seeded.getReviewId()),
                Map.of("review_id", review, "workspace_id", workspace, "practice_id", workspace));
        rows.copy(
                "review_item",
                Map.of("review_id", seeded.getReviewId()),
                Map.of(
                        "review_id",
                        review,
                        "workspace_id",
                        workspace,
                        "practice_id",
                        workspace,
                        "result_id",
                        result,
                        "item_id",
                        item));
        rows.copy(
                "result",
                Map.of("id", seeded.getId()),
                Map.of(
                        "id", result,
                        "review_id", review,
                        "workspace_id", workspace,
                        "practice_id", workspace,
                        "item_id", item,
                        "person_account_id", person,
                        "recorded_at", at));
        var feedback = new HashMap<String, @Nullable Object>();
        feedback.put("id", new UUID(25, number));
        feedback.put("workspace_id", workspace);
        feedback.put("review_id", review);
        feedback.put("item_id", item);
        feedback.put("person_account_id", person);
        feedback.put("state", state);
        feedback.put("delivered_at", state.equals("DELIVERED") ? at : null);
        feedback.put("stop_reason", state.equals("DELIVERED") ? null : "VOLUME_CAPPED");
        rows.copy("feedback", Map.of("id", seededFeedback), feedback);
    }
}
