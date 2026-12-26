package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkShorteningDTO;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An end that ends submitted work earlier than planned is set only with a confirmation that has the current values: how
 * many versions end, how many of them at once, and the new end. Both routes, the workspace's end and a team project's,
 * answer the same.
 */
class TeamWorkEndConfirmationIntegrationTest extends AbstractWorkspaceIntegrationTest {

    enum Route {
        WORKSPACE("/admin/team-work/retention", "defaultProjectEndsOn"),
        TEAM_PROJECT("/admin/team-projects/{teamProjectId}/work-end", "endsOn");

        private final String path;
        private final String dateField;

        Route(String path, String dateField) {
            this.path = path;
            this.dateField = dateField;
        }
    }

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private TeamSubmissions submissions;

    private Workspace workspace;
    private long admin;
    private UUID team;
    private UUID second;

    @BeforeEach
    void setUp() {
        Workspace fixture = WorkspaceTestFixtures.activeWorkspace(
                "confirm-" + UUID.randomUUID().toString().substring(0, 8));
        fixture.setPublicActivityEnabled(false);
        workspace = workspaces.save(fixture);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspaceId());
        admin = Objects.requireNonNull(persistAccount("Ada Admin").getId());
        workspaceMembershipService.createMembership(workspace, admin, WorkspaceRole.ADMIN);
        team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspaceId());
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspaceId(),
                team,
                admin);
        version();
        second = version();
    }

    @ParameterizedTest
    @EnumSource
    void shouldSetTheEndWhenTheConfirmationHasTheCurrentValues(Route route) {
        LocalDate endsOn = today().plusDays(10);
        TeamWorkShorteningDTO asked = refused(put(route, endsOn, null));
        assertThat(asked).isEqualTo(new TeamWorkShorteningDTO(2L, 0L, keepUntil(endsOn)));

        accepted(put(route, endsOn, asked));

        assertThat(ends()).containsOnly(keepUntil(endsOn));
    }

    @ParameterizedTest
    @EnumSource
    void shouldAnswerWithTheNewCountWhenOneMoreVersionIsSubmitted(Route route) {
        LocalDate endsOn = today().plusDays(10);
        TeamWorkShorteningDTO asked = refused(put(route, endsOn, null));
        version();
        List<Instant> before = ends();

        TeamWorkShorteningDTO now = refused(put(route, endsOn, asked));

        assertThat(now).isEqualTo(new TeamWorkShorteningDTO(3L, 0L, keepUntil(endsOn)));
        assertThat(ends()).isEqualTo(before);
        accepted(put(route, endsOn, now));
        assertThat(ends()).hasSize(3).containsOnly(keepUntil(endsOn));
    }

    /** The change waits for a submit that has not committed yet, and then counts its version. */
    @ParameterizedTest
    @EnumSource
    void shouldWaitForARunningSubmitAndThenAnswerWithTheNewCount(Route route) throws Exception {
        LocalDate endsOn = today().plusDays(10);
        TeamWorkShorteningDTO asked = refused(put(route, endsOn, null));
        var submitting = HeldTransaction.holdIn(transactions, jdbc, this::submit);

        var changing = CompletableFuture.supplyAsync(() -> refused(put(route, endsOn, asked)));
        submitting.commitAfter(changing);

        assertThat(changing.get(20, TimeUnit.SECONDS)).isEqualTo(new TeamWorkShorteningDTO(3L, 0L, keepUntil(endsOn)));
        assertThat(ends()).hasSize(3).doesNotContain(keepUntil(endsOn));
    }

    @ParameterizedTest
    @EnumSource
    void shouldAnswerWithTheNewCountWhenOneVersionIsWithdrawn(Route route) {
        LocalDate endsOn = today().plusDays(10);
        TeamWorkShorteningDTO asked = refused(put(route, endsOn, null));
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN' WHERE id = ?", second);
        List<Instant> before = ends();

        assertThat(refused(put(route, endsOn, asked))).isEqualTo(new TeamWorkShorteningDTO(1L, 0L, keepUntil(endsOn)));

        assertThat(ends()).isEqualTo(before);
    }

    /** The confirmation holds the keep-until of a keep period of seven months; the instance keeps work for six. */
    @ParameterizedTest
    @EnumSource
    void shouldAnswerWithTheNewKeepUntilWhenTheConfirmationHasThatOfAnotherKeepPeriod(Route route) {
        LocalDate endsOn = today().plusDays(10);
        List<Instant> before = ends();
        var ofSevenMonths =
                new TeamWorkShorteningDTO(2L, 0L, TeamWorkRetentionService.keepUntil(endsOn, Period.ofMonths(7)));

        assertThat(refused(put(route, endsOn, ofSevenMonths)))
                .isEqualTo(new TeamWorkShorteningDTO(2L, 0L, keepUntil(endsOn)));

        assertThat(ends()).isEqualTo(before);
    }

    /** The confirmation is from before the keep-until, when no version ended at once. */
    @ParameterizedTest
    @EnumSource
    void shouldAnswerWithTheVersionsThatEndAtOnceWhenTheKeepUntilHasPassed(Route route) {
        LocalDate endsOn = today().minusYears(2);
        List<Instant> before = ends();

        assertThat(refused(put(route, endsOn, new TeamWorkShorteningDTO(2L, 0L, keepUntil(endsOn)))))
                .isEqualTo(new TeamWorkShorteningDTO(2L, 2L, keepUntil(endsOn)));

        assertThat(ends()).isEqualTo(before);
    }

    /** A later end that ends no work earlier needs no confirmation, and one that is sent does not matter. */
    @ParameterizedTest
    @EnumSource
    void shouldSetAnEndThatEndsNoWorkEarlierWithAnyConfirmation(Route route) {
        LocalDate endsOn = today().plusYears(2);
        List<Instant> before = ends();

        accepted(put(route, endsOn, null));
        assertThat(stored(route)).isEqualTo(endsOn);
        accepted(put(route, endsOn.plusDays(1), new TeamWorkShorteningDTO(7L, 7L, keepUntil(endsOn))));
        assertThat(stored(route)).isEqualTo(endsOn.plusDays(1));

        assertThat(ends()).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource
    void shouldRefuseAConfirmationWithoutAllThreeValues(Route route) {
        LocalDate endsOn = today().plusDays(10);
        List<Instant> before = ends();
        Map<String, Object> complete = Map.of(
                "versionsShortened",
                2,
                "versionsEndedNow",
                0,
                "keepUntil",
                keepUntil(endsOn).toString());

        for (String field : complete.keySet()) {
            Map<String, Object> incomplete = new HashMap<>(complete);
            incomplete.remove(field);
            put(route, endsOn, incomplete).expectStatus().isBadRequest().expectBody(Void.class);
        }
        for (boolean flag : List.of(true, false)) {
            put(route, endsOn, flag).expectStatus().isBadRequest().expectBody(Void.class);
        }

        assertThat(ends()).isEqualTo(before);
    }

    private WebTestClient.ResponseSpec put(Route route, LocalDate endsOn, @Nullable Object confirm) {
        Map<String, Object> body = new HashMap<>();
        body.put(route.dateField, endsOn.toString());
        if (confirm != null) body.put("confirm", confirm);
        return client.put()
                .uri(uri -> uri.path("/workspaces/{slug}" + route.path)
                        .build(Map.of("slug", workspace.getWorkspaceSlug(), "teamProjectId", team)))
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(body)
                .exchange();
    }

    /** The end that is stored for the route's scope. */
    private LocalDate stored(Route route) {
        String sql = switch (route) {
            case WORKSPACE -> "SELECT default_project_ends_on FROM team_work_retention WHERE workspace_id = ?";
            case TEAM_PROJECT -> "SELECT ends_on FROM team_project_work_end WHERE workspace_id = ?";
        };
        return Objects.requireNonNull(jdbc.queryForObject(sql, LocalDate.class, workspaceId()));
    }

    private static void accepted(WebTestClient.ResponseSpec response) {
        response.expectStatus().isOk().expectBody(Void.class);
    }

    /** The values of the 409 retention-shortens answer, read as the confirmation that a client sends back. */
    private static TeamWorkShorteningDTO refused(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isEqualTo(409)
                .expectBody(TeamWorkShorteningDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private void submit() {
        byte[] document;
        try {
            document = new ClassPathResource("team-review/figma-v1.json").getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        submissions.submit(
                new Sender(workspaceId(), team, admin),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        null,
                        new ItemKind("team.board"),
                        "figma-selection/1",
                        document,
                        "Cup return",
                        null,
                        null,
                        null),
                UUID.randomUUID());
    }

    private UUID version() {
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspaceId(),
                team));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', date_trunc('second', clock_timestamp()) + interval '300 days')",
                version,
                workspaceId(),
                item,
                admin);
        return version;
    }

    /** The stored ends of the workspace's versions, in a fixed order. */
    private List<Instant> ends() {
        return jdbc.query(
                "SELECT expires_at FROM team_item_version WHERE workspace_id = ? ORDER BY id",
                (row, index) -> Objects.requireNonNull(row.getObject(1, Timestamp.class))
                        .toInstant(),
                workspaceId());
    }

    private long workspaceId() {
        return Objects.requireNonNull(workspace.getId());
    }

    private static Instant keepUntil(LocalDate endsOn) {
        return TeamWorkRetentionService.keepUntil(endsOn, Period.ofMonths(6));
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }
}
