package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.practices.review.setup.SetupReviewScheduler;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.context.ApplicationContext;

/**
 * The setup scheduler as its switch turns it on: each due time of a setup starts one review of each repository in the
 * review scope, with the key that names the setup, the due time and the repository. Each test drives its scans until
 * they close, so the next test's ticks find no scan under way.
 *
 * <p>The scheduler is built from the shared scan context, which leaves the switch off, so the class adds no Spring
 * context of its own. Its tick is called directly, as the scan driver's passes are.
 */
@Tag("integration")
class SetupReviewSchedulerIntegrationTest extends ScanEndToEndFixtures {
    private static final String REPOSITORY = "scm.repository";
    private static final BigDecimal BUDGET = new BigDecimal("7.5");

    @Autowired
    private ApplicationContext context;

    private SetupReviewScheduler scheduler;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private ReviewRepository reviewRepository;

    @BeforeEach
    void buildScheduler() {
        // Constructor injection only: no condition, no @Scheduled registration, no proxy.
        scheduler = (SetupReviewScheduler) context.getAutowireCapableBeanFactory()
                .autowire(SetupReviewScheduler.class, AutowireCapableBeanFactory.AUTOWIRE_CONSTRUCTOR, false);
    }

    @Test
    void shouldStartOneReviewOfTheRepositoryWhenTwoTicksRunForOneDueTime() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        sandbox.judgeFiles((slug, path) -> Judgement.met());
        var created = Instant.now().minus(Duration.ofHours(25)).truncatedTo(ChronoUnit.MICROS);
        UUID setup = scheduled(upstream, "DAILY", created);
        var key = SetupReviewRequest.scheduleKey(
                setup, created.plus(Duration.ofDays(1)), upstream.repository().itemId());

        scheduler.run(Instant.now());
        var first = reviews(upstream.workspace(), setup);
        assertThat(first).hasSize(1);
        assertThat(awaitClosed(new Scan(upstream.workspace().getId(), first.getFirst())))
                .as("%s", sandbox.calls)
                .containsEntry("status", "COMPLETE");
        scheduler.run(Instant.now());

        assertThat(reviews(upstream.workspace(), setup))
                .as("one review for one due time")
                .isEqualTo(first);
        assertThat(jdbc.queryForMap(
                        "SELECT origin, requested_by_id, batch_id, request_key, budget_usd FROM review"
                                + " WHERE id = ? AND workspace_id = ?",
                        first.getFirst(),
                        upstream.workspace().getId()))
                .containsEntry("origin", "SCHEDULE")
                .containsEntry("requested_by_id", null)
                .containsEntry("batch_id", null)
                .containsEntry("request_key", key)
                .hasEntrySatisfying(
                        "budget_usd", budget -> assertThat((BigDecimal) budget).isEqualByComparingTo(BUDGET));
    }

    @Test
    void shouldAskAgainWithTheSameKeyOnceTheScanThatWasUnderWayCloses() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        sandbox.judgeFiles((slug, path) -> Judgement.met());
        var created = Instant.now().minus(Duration.ofHours(25)).truncatedTo(ChronoUnit.MICROS);
        UUID setup = scheduled(upstream, "DAILY", created);
        UUID other = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream, "other"));
        var underWay = review(new SetupReviewRequest(
                upstream.workspace().getId(),
                other,
                new ReviewedItem.RepositoryCommit(upstream.repository().itemId(), null, null),
                ReviewOrigin.REQUEST,
                UUID.randomUUID(),
                accountId(upstream.admin())));

        scheduler.run(Instant.now());
        assertThat(reviews(upstream.workspace(), setup))
                .as("a scan is under way")
                .isEmpty();
        assertThat(awaitClosed(underWay)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        scheduler.run(Instant.now());

        var started = reviews(upstream.workspace(), setup);
        assertThat(started).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT request_key FROM review WHERE id = ? AND workspace_id = ?",
                        UUID.class,
                        started.getFirst(),
                        upstream.workspace().getId()))
                .isEqualTo(SetupReviewRequest.scheduleKey(
                        setup,
                        created.plus(Duration.ofDays(1)),
                        upstream.repository().itemId()));
        // The due time's share of the budget: the setup's scheduled reviews since the due time, and no other review.
        long ws = upstream.workspace().getId();
        var due = created.plus(Duration.ofDays(1));
        assertThat(reviewRepository.findScheduledIdsSince(ws, setup, due)).containsExactly(started.getFirst());
        assertThat(reviewRepository.findScheduledIdsSince(ws, other, due))
                .as("a requested review of another setup")
                .isEmpty();
        assertThat(reviewRepository.findScheduledIdsSince(
                        ws, setup, Instant.now().plusSeconds(60)))
                .as("a later due time")
                .isEmpty();
        assertThat(reviewRepository.findScheduledIdsSince(ws + 1_000_000, setup, due))
                .as("another workspace")
                .isEmpty();
        assertThat(awaitClosed(new Scan(upstream.workspace().getId(), started.getFirst())))
                .as("%s", sandbox.calls)
                .containsEntry("status", "COMPLETE");
    }

    @Test
    void shouldSkipASetupThatIsTurnedOffRemovedWithoutACadenceOrForATeam() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        sandbox.judgeFiles((slug, path) -> Judgement.met());
        var created = Instant.now().minus(Duration.ofHours(25)).truncatedTo(ChronoUnit.MICROS);
        UUID turnedOff = scheduled(upstream, "DAILY", created);
        jdbc.update("UPDATE review_setup SET enabled = false WHERE id = ?", turnedOff);
        UUID removed = scheduled(upstream, "DAILY", created);
        jdbc.update("UPDATE review_setup SET removed_at = now() WHERE id = ?", removed);
        UUID requestOnly =
                setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream, "req"));
        // Course policy P2: a team review runs only on request, so a schedule never starts one.
        UUID team = scheduledSetup(upstream.workspace(), "TEAM", "DAILY", created, filePractice(upstream, "team"));

        scheduler.run(Instant.now());
        for (UUID setup : List.of(turnedOff, removed, requestOnly, team))
            assertThat(reviews(upstream.workspace(), setup))
                    .as("setup %s", setup)
                    .isEmpty();

        // The same setup, turned on, is due: the skip came from the setup, not from the workspace.
        jdbc.update("UPDATE review_setup SET enabled = true WHERE id = ?", turnedOff);
        scheduler.run(Instant.now());
        var started = reviews(upstream.workspace(), turnedOff);
        assertThat(started).hasSize(1);
        assertThat(awaitClosed(new Scan(upstream.workspace().getId(), started.getFirst())))
                .as("%s", sandbox.calls)
                .containsEntry("status", "COMPLETE");
    }

    @Test
    void shouldReadTheScheduledSetupsInOneStatementWhateverTheirNumber() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        var practice = filePractice(upstream, "count");
        // Not due yet: created now, so a tick reads them and asks nothing more about them.
        scheduled(upstream.workspace(), Instant.now(), practice);
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            var counts = new ArrayList<Long>();
            for (int more : List.of(0, 5)) {
                for (int i = 0; i < more; i++) scheduled(upstream.workspace(), Instant.now(), practice);
                long before = statistics.getPrepareStatementCount();
                scheduler.run(Instant.now());
                counts.add(statistics.getPrepareStatementCount() - before);
            }
            assertThat(counts.getFirst()).as("statements of one tick").isPositive();
            assertThat(counts.getLast()).as("statements with five more setups").isEqualTo(counts.getFirst());
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    private UUID scheduled(Upstream upstream, String cadence, Instant created) {
        return scheduledSetup(upstream.workspace(), "OPERATIONAL", cadence, created, filePractice(upstream, cadence));
    }

    private void scheduled(Workspace workspace, Instant created, Practice practice) {
        scheduledSetup(workspace, "OPERATIONAL", "DAILY", created, practice);
    }

    /**
     * A setup of a repository with a cadence, written with its creation time: the setup's guard refuses a later change
     * of {@code created_at}, which the due time is computed from.
     */
    private UUID scheduledSetup(
            Workspace workspace, String audience, String cadence, Instant created, Practice practice) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review_setup(id, workspace_id, name, item_kind, audience, evidence_slots, cadence, budget_usd,"
                        + " enabled, created_at) VALUES (?, ?, 'Scheduled check', ?, ?, '[]'::jsonb, ?, ?, true, ?)",
                id,
                workspace.getId(),
                REPOSITORY,
                audience,
                cadence,
                BUDGET,
                Timestamp.from(created));
        jdbc.update(
                "INSERT INTO review_setup_practice(setup_id, practice_id, workspace_id) VALUES (?, ?, ?)",
                id,
                practice.getId(),
                workspace.getId());
        return id;
    }

    private Practice filePractice(Upstream upstream, String name) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return practice(
                upstream.workspace(),
                "files-" + name.toLowerCase(Locale.ROOT) + "-" + suffix,
                List.of("src/**"),
                List.of());
    }

    private List<UUID> reviews(Workspace workspace, UUID setup) {
        return jdbc
                .queryForList(
                        "SELECT id FROM review WHERE setup_id = ? AND workspace_id = ? ORDER BY created_at",
                        UUID.class,
                        setup,
                        workspace.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }
}
