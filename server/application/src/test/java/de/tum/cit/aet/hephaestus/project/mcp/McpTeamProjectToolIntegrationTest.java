package de.tum.cit.aet.hephaestus.project.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.setup.TeamReviewSetupService;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.MembershipRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * {@code list_team_projects} over real HTTP: each team with its review setup and its open items, and nothing about
 * the team's people or work (ADR 0110, update of 2026-12-17).
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class McpTeamProjectToolIntegrationTest extends RealAuthIntegrationTest {

    private static final String TOOL = "list_team_projects";
    private static final String BOARD = "team.board";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private TeamReviewSetupService teamSetups;

    @Autowired
    private ItemIndexService itemIndex;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private Scenario course;
    private long accountId;
    private String accessToken;

    @BeforeEach
    void connectAnAdminClient() {
        course = data.scenario();
        teamMentor(course, true);
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        String cookie = flow.signIn("mcp-teams-" + UUID.randomUUID().toString().substring(0, 8));
        accountId = McpAuthorizationFlow.accountId(cookie);
        var membership = new Membership();
        membership.setWorkspace(course.workspace());
        membership.setId(new Membership.Id(workspace(course), accountId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.save(membership);
        accessToken =
                flow.connect(cookie, course.workspace().getWorkspaceSlug()).accessToken();
    }

    @Test
    void shouldListATeamWithItsReviewSetupAndItsOpenBoardsOnly() {
        UUID team = team(course, "Cups");
        long first = practice(course);
        long second = practice(course);
        var setup = teamSetups.offer(workspace(course), team, List.of(second, first), UUID.randomUUID());
        long board = item(course, team);
        long removed = item(course, team);
        jdbc.sql("UPDATE team_item SET removed_at = now() WHERE id = (SELECT source_id FROM item WHERE id = :id)")
                .param("id", removed)
                .update();
        // A team item that the item index lacks cannot be tried, so it is not listed.
        teamItem(course, team);

        JsonNode row = row(team);

        assertThat(row.propertyNames())
                .containsExactlyInAnyOrder("teamId", "name", "reviewSetup", "items", "moreItems");
        assertThat(row.path("name").asString()).isEqualTo("Cups");
        assertThat(row.path("reviewSetup").propertyNames()).containsExactlyInAnyOrder("setupId", "practiceSlugs");
        assertThat(row.path("reviewSetup").path("setupId").asString())
                .isEqualTo(setup.id().toString());
        assertThat(strings(row.path("reviewSetup").path("practiceSlugs")))
                .containsExactlyElementsOf(
                        List.of(slug(first), slug(second)).stream().sorted().toList());
        assertThat(row.path("items").size()).isOne();
        JsonNode item = row.path("items").path(0);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("itemId", "kind");
        assertThat(item.path("itemId").asString()).isEqualTo(Long.toString(board));
        assertThat(item.path("kind").asString()).isEqualTo(BOARD);
        // try_practice reads the id in the item index and finds the team item through its source id, as here.
        var indexed = itemIndex.findAll(
                workspace(course), List.of(Long.parseLong(item.path("itemId").asString())));
        var ref = Objects.requireNonNull(indexed.get(board));
        assertThat(ref.kind().value()).isEqualTo(BOARD);
        assertThat(jdbc.sql("SELECT team_id FROM team_item WHERE id = :id AND removed_at IS NULL")
                        .param("id", Objects.requireNonNull(ref.sourceId()))
                        .query(UUID.class)
                        .single())
                .isEqualTo(team);
    }

    @Test
    void shouldGiveNoReviewSetupToATeamThatIsOfferedNone() {
        UUID team = team(course, "Saucers");

        JsonNode row = row(team);

        assertThat(row.path("reviewSetup").isNull()).isTrue();
        assertThat(row.path("items").isEmpty()).isTrue();
        assertThat(row.path("moreItems").asBoolean(true)).isFalse();
    }

    @Test
    void shouldListTheTwentyNewestItemsAndSayWhenATeamHasMore() {
        UUID crowded = team(course, "Forks");
        var boards = new ArrayList<Long>();
        for (int i = 0; i <= ListTeamProjectsTool.ITEMS_PER_TEAM; i++) boards.add(item(course, crowded));
        UUID single = team(course, "Knives");
        long only = item(course, single);

        JsonNode many = row(crowded);
        JsonNode one = row(single);

        assertThat(many.path("items")
                        .valueStream()
                        .map(item -> item.path("itemId").asString())
                        .toList())
                .containsExactlyElementsOf(boards.reversed().stream()
                        .limit(ListTeamProjectsTool.ITEMS_PER_TEAM)
                        .map(String::valueOf)
                        .toList());
        assertThat(many.path("moreItems").asBoolean()).isTrue();
        assertThat(one.path("items").size()).isOne();
        assertThat(one.path("items").path(0).path("itemId").asString()).isEqualTo(Long.toString(only));
        assertThat(one.path("moreItems").asBoolean(true)).isFalse();
    }

    @Test
    void shouldSayThatATeamWithExactlyTwentyItemsHasNoMore() {
        UUID team = team(course, "Ladles");
        for (int i = 0; i < ListTeamProjectsTool.ITEMS_PER_TEAM; i++) item(course, team);

        JsonNode row = row(team);

        assertThat(row.path("items").size()).isEqualTo(ListTeamProjectsTool.ITEMS_PER_TEAM);
        assertThat(row.path("moreItems").asBoolean(true)).isFalse();
    }

    @Test
    void shouldListOnlyTheSetupOfTheLatestOfferAndNoneAfterAWithdrawal() {
        UUID team = team(course, "Jugs");
        long first = practice(course);
        long second = practice(course);
        teamSetups.offer(workspace(course), team, List.of(first), UUID.randomUUID());
        var replacement = teamSetups.offer(workspace(course), team, List.of(second), UUID.randomUUID());

        JsonNode offered = row(team).path("reviewSetup");

        assertThat(offered.path("setupId").asString())
                .isEqualTo(replacement.id().toString());
        assertThat(strings(offered.path("practiceSlugs"))).containsExactly(slug(second));

        teamSetups.withdraw(workspace(course), team);

        assertThat(row(team).path("reviewSetup").isNull()).isTrue();
    }

    @Test
    void shouldNeverListATeamOfAnotherWorkspace() {
        var other = data.inAnotherWorkspace(course);
        teamMentor(other, true);
        UUID foreign = team(other, "Cups");
        item(other, foreign);
        UUID own = team(course, "Plates");

        var listed =
                allTeams().stream().map(row -> row.path("teamId").asString()).toList();

        assertThat(listed).contains(own.toString()).doesNotContain(foreign.toString());
    }

    @Test
    void shouldRefuseWithTheNextStepWhileTheTeamMentorIsOff() {
        team(course, "Bowls");
        teamMentor(course, false);

        JsonNode result = response(TOOL, "{}").path("result");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asString()).isEqualTo(ListTeamProjectsTool.MENTOR_OFF);
    }

    @Test
    void shouldRefuseAMemberWhoIsNotAnAdmin() {
        team(course, "Spoons");
        var membership = memberships
                .findByWorkspace_IdAndId_AccountId(workspace(course), accountId)
                .orElseThrow();
        membership.setRole(Membership.WorkspaceRole.MEMBER);
        memberships.save(membership);

        JsonNode result = response(TOOL, "{}").path("result");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asString()).contains("workspace admin");
        assertThat(result.path("structuredContent").path("teams").isMissingNode())
                .isTrue();
    }

    @Test
    void shouldTellAConnectingClientWhereToFindTeams() {
        var initialized = response("initialize", """
                {"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "test", "version": "1"}}
                """);

        assertThat(initialized.path("result").path("instructions").asString()).contains(TOOL);
    }

    /** The team's row, from whichever page holds it. */
    private JsonNode row(UUID team) {
        return allTeams().stream()
                .filter(row -> row.path("teamId").asString().equals(team.toString()))
                .findFirst()
                .orElseThrow();
    }

    private List<JsonNode> allTeams() {
        var rows = new ArrayList<JsonNode>();
        for (int page = 0; ; page++) {
            JsonNode result = response(TOOL, "{\"page\":" + page + "}").path("result");
            assertThat(result.path("isError").asBoolean(true)).isFalse();
            JsonNode content = result.path("structuredContent");
            assertThat(content.propertyNames()).containsExactlyInAnyOrder("teams", "page", "hasMore");
            assertThat(content.path("teams").size()).isLessThanOrEqualTo(ListTeamProjectsTool.PAGE_SIZE);
            content.path("teams").forEach(rows::add);
            if (!content.path("hasMore").asBoolean()) return rows;
        }
    }

    private JsonNode response(String method, String params) {
        String body = method.equals(TOOL) ? """
                {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "%s", "arguments": %s}}
                """.formatted(TOOL, params) : """
                {"jsonrpc": "2.0", "id": 1, "method": "%s", "params": %s}
                """.formatted(method, params);
        return Objects.requireNonNull(
                flow.callTool(accessToken, course.workspace().getWorkspaceSlug(), body)
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody());
    }

    private static List<String> strings(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }

    private long practice(Scenario s) {
        return Objects.requireNonNull(transactions.execute(status -> practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        workspace(s),
                        "team-" + UUID.randomUUID().toString().substring(0, 8),
                        new ItemKind(BOARD),
                        DefinitionTestFixtures.teamBoard(),
                        null,
                        0,
                        s.account().getId(),
                        PracticeState.ACTIVE,
                        null,
                        null))
                .getId()));
    }

    private String slug(long practice) {
        return jdbc.sql("SELECT slug FROM practice WHERE id = :id")
                .param("id", practice)
                .query(String.class)
                .single();
    }

    private UUID team(Scenario s, String name) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :workspace, :name, now())")
                .param("id", id)
                .param("workspace", workspace(s))
                .param("name", name)
                .update();
        return id;
    }

    /** A team item, indexed as a submission indexes it: the id that reviews and trials name. */
    private long item(Scenario s, UUID team) {
        long teamItem = teamItem(s, team);
        return itemIndex
                .upsert(new ItemRegistration(workspace(s), new ItemKind(BOARD), teamItem, null, null))
                .itemId();
    }

    /** The team item row alone, without its entry in the item index. */
    private long teamItem(Scenario s, UUID team) {
        return jdbc.sql("INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (:workspace, :team, :kind, now()) RETURNING id")
                .param("workspace", workspace(s))
                .param("team", team)
                .param("kind", BOARD)
                .query(Long.class)
                .single();
    }

    private void teamMentor(Scenario s, boolean enabled) {
        jdbc.sql("UPDATE workspace SET team_mentor_enabled = :enabled WHERE id = :id")
                .param("enabled", enabled)
                .param("id", workspace(s))
                .update();
    }

    private static long workspace(Scenario s) {
        return Objects.requireNonNull(s.workspace().getId());
    }
}
