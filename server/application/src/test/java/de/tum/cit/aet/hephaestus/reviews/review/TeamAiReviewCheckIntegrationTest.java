package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Which reviews are team work, and what the team AI rule answers for them. */
class TeamAiReviewCheckIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ScanReportTestData scans;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private Practices practices;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** The check as the server wires it: it reads the workspace's team mentor setting, which is off by default. */
    @Autowired
    private TeamAiReviewCheck byDefault;

    @Autowired
    private TeamAiPermission rule;

    @Autowired
    private JdbcTemplate jdbc;

    private ReviewIntegrationData.Scenario course;
    private long workspace;
    private final List<Long> asked = new ArrayList<>();

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = data.scenario();
        workspace = Objects.requireNonNull(course.workspace().getId());
    }

    @Test
    void shouldRefuseATeamAudienceByDefaultAlsoWhenItReviewsNoTeamItem() {
        UUID review = review(item("scm.repository"), "SCAN", "REPOSITORY_COMMIT", "TEAM", team());

        assertThat(byDefault.permits(workspace, review)).isFalse();
        assertThat(listing(workspace).permits(workspace, review)).isTrue();
        assertThat(asked).containsExactly(workspace);
    }

    /**
     * P2 rows 1, 3 and 13: team work may reach a model exactly while its workspace has the team mentor on. The rule reads
     * the setting at each question, so a change applies to the next one. Another workspace's setting permits nothing
     * here, and a workspace that does not exist permits nothing.
     */
    @Test
    void shouldPermitTeamWorkOnlyWhileItsWorkspaceHasTheTeamMentorOn() {
        UUID review = review(item("team.item"), "ITEM", "ITEM_REVISION", "TEAM", team());
        long other = Objects.requireNonNull(
                data.inAnotherWorkspace(course).workspace().getId());
        assertThat(byDefault.permits(workspace, review)).isFalse();

        teamMentor(other, true);
        assertThat(byDefault.permits(workspace, review)).isFalse();

        teamMentor(workspace, true);
        assertThat(byDefault.permits(workspace, review)).isTrue();

        teamMentor(workspace, false);
        assertThat(byDefault.permits(workspace, review)).isFalse();
        assertThat(rule.permitsTeamWork(Long.MAX_VALUE)).isFalse();
    }

    @Test
    void shouldTreatAReviewOfATeamItemAsTeamWorkWhateverItsAudienceSays() {
        UUID personal = review(item("team.item"), "ITEM", "ITEM_REVISION", "PERSONAL", null);

        assertThat(byDefault.permits(workspace, personal)).isFalse();
        assertThat(listing(workspace).permits(workspace, personal)).isTrue();
        assertThat(listing(workspace + 1).permits(workspace, personal)).isFalse();
    }

    /**
     * The scan writer checks each file against the kind that the pinned practice declares. A scan whose
     * practice lists team items is therefore team work, read from the practice without the assignments. No practice
     * lists team items yet, and a practice version never changes, so the fixture writes the declared kind, and the kind of
     * the file that matches it, past the triggers in its own transaction. An item review of the same practice stays
     * personal.
     */
    @Test
    void shouldTreatAScanWhosePracticeListsTeamItemsAsTeamWork() {
        var scanned = scans.scenario();
        long owner = Objects.requireNonNull(scanned.owner().workspace().getId());
        UUID scan = scans.scan(scanned, ReviewStatus.RUNNING, Instant.now()).getId();
        UUID itemReview = running(scanned.owner()).getId();
        assertThat(byDefault.permits(owner, scan)).isTrue();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE practice_version SET definition = jsonb_set(definition, '{scan,itemKind}', '\"team.file\"')"
                            + " WHERE id = ?",
                    scanned.owner().practice().getCurrentVersion().getId());
            jdbc.update(
                    "UPDATE item SET kind = 'team.file' WHERE id = ?",
                    scanned.file().getId());
        });

        assertThat(byDefault.permits(owner, scan)).isFalse();
        // An item review's only assignment is its own item, so the practice's scan section does not make it team work.
        assertThat(byDefault.permits(owner, itemReview)).isTrue();
        teamMentor(owner, true);
        assertThat(byDefault.permits(owner, scan)).isTrue();
    }

    @Test
    void shouldRefuseAScanWhileKeepingTheFactsOfItsUnreadablePin() {
        var scanned = scans.scenario();
        long owner = Objects.requireNonNull(scanned.owner().workspace().getId());
        UUID scan = scans.scan(scanned, ReviewStatus.RUNNING, Instant.now()).getId();
        var practice = scanned.owner().practice();
        var pinned = practice.getCurrentVersion();
        long pin = Objects.requireNonNull(pinned.getId());
        versions.append(practice, DefinitionTestFixtures.rename(versions.definitionOf(pinned), "New scan title"), null);
        assertThat(practice.getCurrentVersion().getId()).isNotEqualTo(pin);
        assertThat(listing(owner).permits(owner, scan)).isTrue();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update("UPDATE practice_version SET definition = definition - 'guidance' WHERE id = ?", pin);
        });

        var facts =
                Objects.requireNonNull(practices.versions(owner, Set.of(pin)).get(pin));
        assertThat(facts.practiceId()).isEqualTo(practice.getId());
        assertThat(facts.readable()).isFalse();
        assertThat(listing(owner).permits(owner, scan)).isFalse();
    }

    /** A scan pin that Practices does not answer for cannot be checked, so no model call runs for it. */
    @Test
    void shouldRefuseAScanWhosePinnedVersionIsMissing() {
        var scanned = scans.scenario();
        long owner = Objects.requireNonNull(scanned.owner().workspace().getId());
        UUID scan = scans.scan(scanned, ReviewStatus.RUNNING, Instant.now()).getId();
        var nothing = mock(Practices.class);
        when(nothing.versions(anyLong(), anySet())).thenReturn(Map.of());
        TeamAiPermission rule = id -> {
            asked.add(id);
            return true;
        };

        assertThat(listing(owner).permits(owner, scan)).isTrue();
        asked.clear();
        assertThat(new TeamAiReviewCheckService(reviews, nothing, items, rule).permits(owner, scan))
                .isFalse();
        assertThat(asked).isEmpty();
    }

    /** P3 C6: only a kind under {@code team.} is team work, so a near name does not ask the rule. */
    @Test
    void shouldTreatOnlyAKindUnderTheTeamPrefixAsTeamWork() {
        UUID near = review(item("teamx.item"), "ITEM", "ITEM_REVISION", "PERSONAL", null);

        assertThat(listing().permits(workspace, near)).isTrue();
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldNotAskTheRuleAboutPersonalOrOperationalReviewsOfOtherWork() {
        UUID personal = running(course).getId();
        UUID operational = review(item("scm.repository"), "SCAN", "REPOSITORY_COMMIT", "OPERATIONAL", null);
        UUID trial = review(item("scm.pull_request"), "ITEM", "ITEM_REVISION", "OPERATIONAL", null);

        for (UUID review : List.of(personal, operational, trial)) {
            assertThat(listing().permits(workspace, review)).isTrue();
        }
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldRefuseAReviewThatTheWorkspaceDoesNotHold() {
        var other = data.inAnotherWorkspace(course);
        UUID elsewhere = running(other).getId();

        assertThat(listing(workspace).permits(workspace, elsewhere)).isFalse();
        assertThat(listing(workspace).permits(workspace, UUID.randomUUID())).isFalse();
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldPassOnAFailureOfTheRuleInsteadOfAnswering() {
        UUID review = review(item("team.item"), "ITEM", "ITEM_REVISION", "PERSONAL", null);
        var check = new TeamAiReviewCheckService(reviews, practices, items, id -> {
            throw new IllegalStateException("The rule cannot be read");
        });

        assertThatThrownBy(() -> check.permits(workspace, review)).hasMessage("The rule cannot be read");
    }

    /** A running review of the scenario's own pull request, about its developer. */
    private Review running(ReviewIntegrationData.Scenario scenario) {
        long developer = Objects.requireNonNull(scenario.account().getId());
        return data.activeReview(scenario, developer, ReviewStatus.RUNNING, Instant.now(), null);
    }

    /** The check with a rule that permits the listed workspaces and records each question. */
    private TeamAiReviewCheck listing(Long... permitted) {
        TeamAiPermission rule = id -> {
            asked.add(id);
            return List.of(permitted).contains(id);
        };
        return new TeamAiReviewCheckService(reviews, practices, items, rule);
    }

    private void teamMentor(long workspaceId, boolean on) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", on, workspaceId);
    }

    private UUID team() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                workspace);
        return id;
    }

    private long item(String kind) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, ?, ?, now()) RETURNING id",
                Long.class,
                workspace,
                kind,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
    }

    private UUID review(long item, String kind, String versionKind, String audience, @Nullable UUID team) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, audience_team_id, budget_usd)"
                        + " VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), ?, 'v1', 'REQUEST', now(), ?, ?, ?, ?)",
                id,
                workspace,
                item,
                item,
                workspace,
                kind,
                versionKind,
                audience,
                team,
                // The database requires a budget of every scan, and a workspace has one open scan at a time.
                "SCAN".equals(kind) ? BigDecimal.TEN : null);
        return id;
    }
}
