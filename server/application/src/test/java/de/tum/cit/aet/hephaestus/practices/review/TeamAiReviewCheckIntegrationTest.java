package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Which reviews are team work, and what the team AI rule answers for them. */
class TeamAiReviewCheckIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewItemRepository members;

    @Autowired
    private ItemIndexService items;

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
        UUID older = review(item("team.item"), "ITEM", null, null, null);
        UUID personal = review(item("team.item"), "ITEM", "ITEM_REVISION", "PERSONAL", null);

        for (UUID review : List.of(older, personal)) {
            assertThat(byDefault.permits(workspace, review)).isFalse();
            assertThat(listing(workspace).permits(workspace, review)).isTrue();
            assertThat(listing(workspace + 1).permits(workspace, review)).isFalse();
        }
    }

    /**
     * The database confines an assignment to the review's item or to a file that a scan lists below it, and no practice
     * scans team items. The check still reads the assignments, so a later scan of team items cannot pass it.
     */
    @Test
    void shouldTreatOneTeamItemAmongTheAssignmentsAsTeamWork() {
        var review = running(course);
        assertThat(byDefault.permits(workspace, review.getId())).isTrue();
        var assigned = mock(ReviewItemRepository.class);
        when(assigned.itemIds(workspace, review.getId())).thenReturn(List.of(review.getItemId(), item("team.item")));
        var check = new TeamAiReviewCheckService(reviews, assigned, items, id -> false);

        assertThat(check.permits(workspace, review.getId())).isFalse();
    }

    @Test
    void shouldNotAskTheRuleAboutPersonalOperationalOrOlderReviewsOfOtherWork() {
        UUID personal = running(course).getId();
        UUID operational = review(item("scm.repository"), "SCAN", "REPOSITORY_COMMIT", "OPERATIONAL", null);
        UUID trial = review(item("scm.pull_request"), "ITEM", "ITEM_REVISION", "OPERATIONAL", null);
        UUID older = review(item("scm.issue"), "ITEM", null, null, null);

        for (UUID review : List.of(personal, operational, trial, older)) {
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
    void shouldFindATeamItemAmongMoreItemsThanOneStatementBindsAndOnlyInItsOwnWorkspace() {
        long team = item("team.item");
        var many = LongStream.concat(LongStream.rangeClosed(-100_000, -1), LongStream.of(team))
                .boxed()
                .toList();

        assertThat(items.anyInNamespace(workspace, many, "team")).isTrue();
        assertThat(items.anyInNamespace(workspace + 1, many, "team")).isFalse();
    }

    @Test
    void shouldPassOnAFailureOfTheRuleInsteadOfAnswering() {
        UUID review = review(item("team.item"), "ITEM", null, null, null);
        var check = new TeamAiReviewCheckService(reviews, members, items, id -> {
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
        return new TeamAiReviewCheckService(reviews, members, items, rule);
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

    private UUID review(
            long item, String kind, @Nullable String versionKind, @Nullable String audience, @Nullable UUID team) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, audience_team_id, budget_usd)"
                        + " VALUES (?, ?, ?, ?, 'v1', 'REQUEST', now(), ?, ?, ?, ?)",
                id,
                workspace,
                item,
                kind,
                versionKind,
                audience,
                team,
                // The database requires a budget of every scan, and a workspace has one open scan at a time.
                "SCAN".equals(kind) ? BigDecimal.TEN : null);
        return id;
    }
}
