package de.tum.cit.aet.hephaestus.workspaces.project.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupService;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The team project tools over real HTTP (ADR 0110, update of 2026-12-17). {@code list_team_projects} gives each team
 * with its review setup and its open items, and nothing about the team's people or work. {@code set_team_review_setup}
 * and {@code remove_team_review_setup} change the setup as the web route does, with the same audit row.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class McpTeamProjectToolIntegrationTest extends RealAuthIntegrationTest {

    private static final String TOOL = "list_team_projects";
    private static final String SET = "set_team_review_setup";
    private static final String REMOVE = "remove_team_review_setup";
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
    private PracticeRepository practiceRepository;

    @Autowired
    private ItemIndexService itemIndex;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private Scenario course;
    private long accountId;
    private String cookie;
    private String accessToken;
    private String writeToken;

    @BeforeEach
    void connectAnAdminClient() {
        course = data.scenario();
        teamMentor(course, true);
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        cookie = flow.signIn("mcp-teams-" + UUID.randomUUID().toString().substring(0, 8));
        accountId = McpAuthorizationFlow.accountId(cookie);
        var membership = new Membership();
        membership.setWorkspace(course.workspace());
        membership.setId(new Membership.Id(workspace(course), accountId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.save(membership);
        accessToken =
                flow.connect(cookie, course.workspace().getWorkspaceSlug()).accessToken();
        writeToken = flow.connect(cookie, course.workspace().getWorkspaceSlug(), "practices:read practices:write")
                .accessToken();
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
                .containsExactlyInAnyOrder("teamId", "name", "newestSubmittedAt", "reviewSetup", "items", "moreItems");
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
    void shouldGiveTheWebListAndTheToolTheSameReviewSetupForEachTeam() {
        UUID offered = team(course, "Cups");
        UUID bare = team(course, "Saucers");
        teamSetups.offer(workspace(course), offered, List.of(practice(course), practice(course)), UUID.randomUUID());

        JsonNode web = webTeams();

        // The web leaves out a null property, as every route does, and the tool writes it as null.
        assertThat(webSetup(web, offered)).isEqualTo(row(offered).path("reviewSetup"));
        assertThat(webSetup(web, offered).propertyNames()).containsExactlyInAnyOrder("setupId", "practiceSlugs");
        assertThat(webSetup(web, offered).path("practiceSlugs").size()).isEqualTo(2);
        assertThat(webSetup(web, bare).isMissingNode()).isTrue();
        assertThat(row(bare).path("reviewSetup").isNull()).isTrue();
    }

    private static JsonNode webSetup(JsonNode web, UUID team) {
        return web.valueStream()
                .filter(row -> row.path("id").asString().equals(team.toString()))
                .findFirst()
                .orElseThrow()
                .path("reviewSetup");
    }

    /** The web list of the workspace's team projects, as the signed-in admin reads it. */
    private JsonNode webTeams() {
        return Objects.requireNonNull(webTestClient
                        .get()
                        .uri(
                                "/workspaces/{slug}/admin/team-projects?size=100",
                                course.workspace().getWorkspaceSlug())
                        .header(HttpHeaders.COOKIE, cookieName + "=" + cookie)
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody())
                .path("content");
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
    void shouldGiveEachTeamTheTimeOfItsNewestSubmissionOfAnOpenItem() {
        UUID team = team(course, "Mugs");
        member(course, team);
        long first = teamItem(course, team);
        long second = teamItem(course, team);
        long removed = teamItem(course, team);
        version(course, first, 1, "2026-12-01T09:00:00Z");
        version(course, first, 2, "2026-12-03T10:15:30Z");
        version(course, second, 1, "2026-12-02T08:00:00Z");
        // A removed item's versions are withdrawn with it, and its time does not count.
        version(course, removed, 1, "2026-12-05T00:00:00Z");
        jdbc.sql("UPDATE team_item SET removed_at = now() WHERE id = :id")
                .param("id", removed)
                .update();
        UUID other = team(course, "Bowls");
        member(course, other);
        version(course, teamItem(course, other), 1, "2026-12-04T00:00:00Z");

        assertThat(row(team).path("newestSubmittedAt").asString()).isEqualTo("2026-12-03T10:15:30Z");
        assertThat(row(other).path("newestSubmittedAt").asString()).isEqualTo("2026-12-04T00:00:00Z");
    }

    @Test
    void shouldGiveNoSubmissionTimeToATeamWhoseItemsHaveNoVersionYet() {
        UUID team = team(course, "Jugs");
        item(course, team);

        JsonNode row = row(team);

        assertThat(row.path("items").size()).isOne();
        assertThat(row.has("newestSubmittedAt")).isTrue();
        assertThat(row.path("newestSubmittedAt").isNull()).isTrue();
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

        assertThat(initialized.path("result").path("instructions").asString()).contains(TOOL, SET, REMOVE);
    }

    @Test
    void shouldOfferTheTeamThePracticesBySlugAndRecordItAsTheWebRouteDoes() {
        UUID team = team(course, "Kettles");
        long first = practice(course);
        long second = practice(course);

        JsonNode set = structured(call(writeToken, SET, setArguments(team, slug(second), slug(first))));

        assertThat(set.propertyNames()).containsExactlyInAnyOrder("setupId", "practiceSlugs");
        UUID setup = UUID.fromString(set.path("setupId").asString());
        assertThat(strings(set.path("practiceSlugs")))
                .containsExactlyElementsOf(
                        List.of(slug(first), slug(second)).stream().sorted().toList());
        assertThat(standing(team)).containsExactly(setup);
        assertThat(jdbc.sql(
                                "SELECT practice_id FROM review_setup_practice WHERE setup_id = :setup ORDER BY practice_id")
                        .param("setup", setup)
                        .query(Long.class)
                        .list())
                .containsExactly(Math.min(first, second), Math.max(first, second));
        assertThat(row(team).path("reviewSetup").path("setupId").asString()).isEqualTo(setup.toString());
        assertThat(audit(team)).singleElement().satisfies(audit -> {
            assertThat(audit)
                    .containsEntry("action", "UPDATED")
                    .containsEntry("mcp_client_grant_id", grantOf(writeToken))
                    .containsEntry("old_value", "{\"reviewSetupId\":null,\"practiceIds\":null}")
                    .containsEntry(
                            "new_value",
                            "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d,%d]}"
                                    .formatted(setup, Math.min(first, second), Math.max(first, second)));
        });
    }

    @Test
    void shouldReplaceTheTeamsSetOnEachCall() {
        UUID team = team(course, "Pans");
        long first = practice(course);
        long second = practice(course);

        UUID earlier = setupId(structured(call(writeToken, SET, setArguments(team, slug(first)))));
        UUID later = setupId(structured(call(writeToken, SET, setArguments(team, slug(second)))));

        assertThat(later).isNotEqualTo(earlier);
        assertThat(standing(team)).containsExactly(later);
        assertThat(strings(row(team).path("reviewSetup").path("practiceSlugs"))).containsExactly(slug(second));
        assertThat(audit(team)).hasSize(2);
    }

    @Test
    void shouldAnswerARepeatedCallWithTheSameSetupAndWriteNothing() {
        UUID team = team(course, "Trays");
        long first = practice(course);
        long second = practice(course);

        UUID setup = setupId(structured(call(writeToken, SET, setArguments(team, slug(first), slug(second)))));
        UUID repeated = setupId(structured(call(writeToken, SET, setArguments(team, slug(second), slug(first)))));

        assertThat(repeated).isEqualTo(setup);
        assertThat(setupsOf(team)).containsExactly(setup);
        assertThat(audit(team)).hasSize(1);
        AuditedRequestCheck.acceptUnchanged(
                tool("de.tum.cit.aet.hephaestus.workspaces.mcp.SetTeamReviewSetupTool"), "call");
    }

    @Test
    void shouldOfferASetAgainAfterAnotherSet() {
        UUID team = team(course, "Mugs");
        long first = practice(course);
        long second = practice(course);

        UUID a = setupId(structured(call(writeToken, SET, setArguments(team, slug(first)))));
        UUID b = setupId(structured(call(writeToken, SET, setArguments(team, slug(second)))));
        UUID again = setupId(structured(call(writeToken, SET, setArguments(team, slug(first)))));

        assertThat(List.of(a, b, again)).doesNotHaveDuplicates();
        assertThat(standing(team)).containsExactly(again);
        assertThat(strings(row(team).path("reviewSetup").path("practiceSlugs"))).containsExactly(slug(first));
        assertThat(audit(team)).hasSize(3);
    }

    @Test
    void shouldRemoveTheSetupAndRecordItOnce() {
        UUID team = team(course, "Sieves");
        long practice = practice(course);
        UUID setup = setupId(structured(call(writeToken, SET, setArguments(team, slug(practice)))));

        JsonNode removed = structured(call(writeToken, REMOVE, removeArguments(team)));
        JsonNode repeated = structured(call(writeToken, REMOVE, removeArguments(team)));

        assertThat(removed.propertyNames()).containsExactly("removed");
        assertThat(removed.path("removed").asString()).isEqualTo(team.toString());
        assertThat(repeated.path("removed").asString()).isEqualTo(team.toString());
        assertThat(standing(team)).isEmpty();
        assertThat(row(team).path("reviewSetup").isNull()).isTrue();
        assertThat(audit(team))
                .hasSize(2)
                .last()
                .satisfies(audit -> assertThat(audit)
                        .containsEntry("mcp_client_grant_id", grantOf(writeToken))
                        .containsEntry(
                                "old_value",
                                "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d]}".formatted(setup, practice))
                        .containsEntry("new_value", "{\"reviewSetupId\":null,\"practiceIds\":null}"));
        AuditedRequestCheck.acceptUnchanged(
                tool("de.tum.cit.aet.hephaestus.workspaces.mcp.RemoveTeamReviewSetupTool"), "call");
    }

    @Test
    void shouldNameEverySlugThatNamesNoPracticeInUseAndOfferNothing() {
        UUID team = team(course, "Graters");
        long inUse = practice(course);
        long draft = practice(course, PracticeState.DRAFT);

        JsonNode result = call(writeToken, SET, setArguments(team, slug(inUse), "zz-no-such-practice", slug(draft)));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asString())
                .contains(List.of(slug(draft), "zz-no-such-practice").stream()
                        .sorted()
                        .collect(Collectors.joining(", ")))
                .doesNotContain(slug(inUse))
                .contains("list_practices");
        assertThat(setupsOf(team)).isEmpty();
        assertThat(audit(team)).isEmpty();
    }

    @Test
    void shouldRefusePracticesOfMixedItemKindsAndKeepTheTeamsSetup() {
        UUID team = team(course, "Whisks");
        long board = practice(course);
        UUID earlier = setupId(structured(call(writeToken, SET, setArguments(team, slug(board)))));
        String pullRequests = course.practice().getSlug();

        JsonNode result = call(writeToken, SET, setArguments(team, slug(board), pullRequests));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asString())
                .isEqualTo("Choose practices that review the same kind of team work.");
        assertThat(setupsOf(team)).containsExactly(earlier);
        assertThat(audit(team)).hasSize(1);
    }

    @Test
    void shouldAnswerATeamOfAnotherWorkspaceAsAMissingTeam() {
        var other = data.inAnotherWorkspace(course);
        teamMentor(other, true);
        UUID foreign = team(other, "Cups");
        String slug = slug(practice(course));

        JsonNode foreignSet = call(writeToken, SET, setArguments(foreign, slug));
        JsonNode missingSet = call(writeToken, SET, setArguments(UUID.randomUUID(), slug));
        JsonNode foreignRemove = call(writeToken, REMOVE, removeArguments(foreign));
        JsonNode missingRemove = call(writeToken, REMOVE, removeArguments(UUID.randomUUID()));

        for (JsonNode result : List.of(foreignSet, missingSet, foreignRemove, missingRemove)) {
            assertThat(result.path("isError").asBoolean()).isTrue();
            assertThat(result.path("structuredContent").isMissingNode()).isTrue();
        }
        assertThat(text(foreignSet)).isEqualTo(text(missingSet)).contains("no team project", "list_team_projects");
        assertThat(text(foreignRemove)).isEqualTo(text(missingRemove)).contains("no team project");
        assertThat(setupsOf(foreign)).isEmpty();
        assertThat(audit(foreign)).isEmpty();
    }

    @Test
    void shouldRefuseBothToolsWhileTheTeamMentorIsOffAndKeepTheSetup() {
        UUID team = team(course, "Funnels");
        long first = practice(course);
        long second = practice(course);
        UUID setup = setupId(structured(call(writeToken, SET, setArguments(team, slug(first)))));
        teamMentor(course, false);

        JsonNode set = call(writeToken, SET, setArguments(team, slug(second)));
        // The team is checked before the slugs, so an unknown slug gets the same reason.
        JsonNode unknownSlug = call(writeToken, SET, setArguments(team, "zz-no-such-practice"));
        JsonNode removed = call(writeToken, REMOVE, removeArguments(team));

        for (JsonNode result : List.of(set, unknownSlug, removed)) {
            assertThat(result.path("isError").asBoolean()).isTrue();
            assertThat(text(result)).contains("team mentor is off");
        }
        assertThat(text(unknownSlug)).isEqualTo(text(set)).doesNotContain("zz-no-such-practice");
        assertThat(standing(team)).containsExactly(setup);
        assertThat(audit(team)).hasSize(1);
    }

    @Test
    void shouldAskForTheWriteScopeWhenTheGrantOnlyReads() {
        UUID team = team(course, "Colanders");
        String slug = slug(practice(course));

        for (var call : List.of(request(SET, setArguments(team, slug)), request(REMOVE, removeArguments(team)))) {
            assertThat(flow.callTool(accessToken, course.workspace().getWorkspaceSlug(), call)
                            .expectStatus()
                            .isForbidden()
                            .returnResult(Void.class)
                            .getResponseHeaders()
                            .getFirst(HttpHeaders.WWW_AUTHENTICATE))
                    .contains("error=\"insufficient_scope\"")
                    .contains("scope=\"practices:write\"");
        }
        assertThat(setupsOf(team)).isEmpty();
        assertThat(audit(team)).isEmpty();
    }

    @Test
    void shouldRefuseAnEmptyOrRepeatedListOfSlugsAndOfferNothing() {
        UUID team = team(course, "Tongs");
        String slug = slug(practice(course));

        for (var arguments : List.of(setArguments(team), setArguments(team, slug, slug))) {
            JsonNode result = call(writeToken, SET, arguments);

            // The SDK checks the input schema (minItems, uniqueItems) before the tool runs.
            assertThat(result.path("isError").asBoolean()).isTrue();
            assertThat(text(result)).startsWith("Tool (" + SET + ") input validation failed:");
        }
        assertThat(setupsOf(team)).isEmpty();
    }

    @Test
    void shouldSetASetAgainAfterTheSetupWasRemoved() {
        UUID team = team(course, "Ramekins");
        long practice = practice(course);

        UUID first = setupId(structured(call(writeToken, SET, setArguments(team, slug(practice)))));
        structured(call(writeToken, REMOVE, removeArguments(team)));
        UUID second = setupId(structured(call(writeToken, SET, setArguments(team, slug(practice)))));
        structured(call(writeToken, REMOVE, removeArguments(team)));
        UUID third = setupId(structured(call(writeToken, SET, setArguments(team, slug(practice)))));

        assertThat(List.of(first, second, third)).doesNotHaveDuplicates();
        assertThat(standing(team)).containsExactly(third);
        assertThat(setupsOf(team)).containsExactly(first, second, third);
        assertThat(audit(team))
                .extracting(audit -> audit.get("new_value"))
                .containsExactly(
                        snapshot(first, practice),
                        NO_SETUP,
                        snapshot(second, practice),
                        NO_SETUP,
                        snapshot(third, practice));
    }

    @Test
    void shouldSetASetAgainAfterAWithdrawalThroughTheWebRoute() {
        UUID team = team(course, "Cruets");
        long practice = practice(course);
        UUID first = setupId(structured(call(writeToken, SET, setArguments(team, slug(practice)))));

        // What the web route's DELETE calls.
        teamSetups.withdraw(workspace(course), team);
        UUID second = setupId(structured(call(writeToken, SET, setArguments(team, slug(practice)))));

        assertThat(second).isNotEqualTo(first);
        assertThat(standing(team)).containsExactly(second);
        assertThat(audit(team)).hasSize(3);
    }

    @Test
    void shouldKeepASetupThatTheWebRouteOfferedWhenTheToolSetsTheSameSet() {
        UUID team = team(course, "Carafes");
        long first = practice(course);
        long second = practice(course);

        // What the web route's POST calls, with the fresh request key that the web app sends.
        var web = teamSetups.offer(workspace(course), team, List.of(first), UUID.randomUUID());
        UUID same = setupId(structured(call(writeToken, SET, setArguments(team, slug(first)))));
        UUID other = setupId(structured(call(writeToken, SET, setArguments(team, slug(second)))));
        var webAgain = teamSetups.offer(workspace(course), team, List.of(first), UUID.randomUUID());
        UUID sameAgain = setupId(structured(call(writeToken, SET, setArguments(team, slug(first)))));

        assertThat(same).isEqualTo(web.id());
        assertThat(other).isNotIn(web.id(), webAgain.id());
        assertThat(sameAgain).isEqualTo(webAgain.id());
        assertThat(setupsOf(team)).containsExactly(web.id(), other, webAgain.id());
        assertThat(audit(team)).hasSize(3);
        AuditedRequestCheck.acceptUnchanged(
                tool("de.tum.cit.aet.hephaestus.workspaces.mcp.SetTeamReviewSetupTool"), "call");
    }

    @Test
    void shouldRefuseTheTeamsCurrentSetWhileOneOfItsPracticesIsStoppedAsTheWebRouteDoes() {
        UUID team = team(course, "Saltcellars");
        long reviewed = practice(course);
        long stopped = practice(course);
        UUID setup = setupId(structured(call(writeToken, SET, setArguments(team, slug(reviewed), slug(stopped)))));
        stop(stopped);

        JsonNode result = call(writeToken, SET, setArguments(team, slug(reviewed), slug(stopped)));
        var web = catchThrowableOfType(
                ResponseStatusException.class,
                () -> teamSetups.offer(workspace(course), team, List.of(reviewed, stopped), UUID.randomUUID()));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result))
                .isEqualTo("Hephaestus does not review these practices on this team work: " + slug(stopped)
                        + ". Choose practices that Hephaestus reviews.")
                .isEqualTo(web.getReason());
        assertThat(setupsOf(team)).containsExactly(setup);
        assertThat(audit(team)).hasSize(1);
    }

    @Test
    void shouldRefuseASlugOfAnotherWorkspaceAsAnUnknownSlug() {
        var other = data.inAnotherWorkspace(course);
        UUID team = team(course, "Butterdishes");
        String foreign = slug(practice(other));

        JsonNode result = call(writeToken, SET, setArguments(team, foreign));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result)).startsWith("These slugs name no practice in use: " + foreign + ".");
        assertThat(setupsOf(team)).isEmpty();
        assertThat(audit(team)).isEmpty();
    }

    @Test
    void shouldRefuseInvalidPageSizesAndCursorsForSavedCases() {
        for (var arguments : List.of(
                "{\"size\":0}",
                "{\"size\":51}",
                "{\"size\":1.5}",
                "{\"size\":\"2\"}",
                "{\"cursor\":\"\"}",
                "{\"cursor\":\"   \"}",
                "{\"cursor\":2}")) {
            var result = call(writeToken, "list_practice_cases", arguments);
            assertThat(result.path("isError").asBoolean()).as(arguments).isTrue();
            assertThat(result.path("_meta")
                            .path("build.hephaestus/problem")
                            .path("status")
                            .asInt())
                    .as(arguments)
                    .isEqualTo(400);
        }
        for (var size : List.of(1, 50)) {
            var page = privateResult("list_practice_cases", "{\"size\":" + size + "}");
            assertThat(page.path("cases").size()).isZero();
        }
    }

    @Test
    void shouldPlanBeforeStartingAndKeepSavedWorkPrivateEvenFromAnotherAdmin(
            @Autowired LlmConnectionRepository connections,
            @Autowired LlmModelRepository models,
            @Autowired WorkspaceModelAssignmentRepository bindings,
            @Autowired LlmModelResolver resolver,
            @Autowired JsonMapper mapper,
            @Autowired LlmModelPriceRepository prices,
            @Autowired TeamSubmissions submissions) {
        AdmittedReviewJobFixtures.snapshot(course.workspace(), connections, models, bindings, resolver, mapper);
        var binding = bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                        workspace(course), ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.UNDECLARED)
                .orElseThrow();
        var price = new LlmModelPrice();
        price.setModel(Objects.requireNonNull(binding.getInstanceModel()));
        price.setPricingMode(PricingMode.NO_CHARGE);
        price.setNote("No charge for the test model.");
        price.setEffectiveFrom(Instant.now());
        prices.saveAndFlush(price);
        var team = team(course, "Cups");
        member(course, team);
        var other = anotherAdmin(team);
        var practice = practice(course, PracticeState.DRAFT);
        var version = jdbc.sql("SELECT current_version_id FROM practice WHERE workspace_id=:ws AND id=:id")
                .param("ws", workspace(course))
                .param("id", practice)
                .query(Long.class)
                .single()
                .toString();
        String board = """
                {"normalizer":"figma-selection/1","elements":[\
                {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at counter 19"}],"limitations":[]}\
                """;
        var submitted = submissions.submit(
                new Sender(workspace(course), team, accountId),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        null,
                        new ItemKind(BOARD),
                        "figma-selection/1",
                        board.getBytes(StandardCharsets.UTF_8),
                        "Cups",
                        null,
                        null,
                        null),
                UUID.randomUUID());
        long item = itemIndex
                .findSource(workspace(course), BOARD, submitted.itemId())
                .orElseThrow()
                .itemId();
        var save = mapper.writeValueAsString(Map.of(
                "practiceSlug",
                slug(practice),
                "itemId",
                Long.toString(item),
                "submittedVersionId",
                submitted.versionId().toString(),
                "note",
                "private-note"));
        flow.callTool(accessToken, course.workspace().getWorkspaceSlug(), request("save_practice_case", save))
                .expectStatus()
                .isForbidden();
        var saved = privateResult("save_practice_case", save);
        var ref = saved.path("caseRef").asString();
        flow.callTool(accessToken, course.workspace().getWorkspaceSlug(), request("list_practice_cases", "{}"))
                .expectStatus()
                .isForbidden();
        var listed = privateResult("list_practice_cases", "{}");
        assertThat(listed.path("nextCursor").isNull()).isTrue();
        var found = listed.path("cases").path(0);
        assertThat(found.path("caseRef").asString()).isEqualTo(ref);
        assertThat(found.path("itemId").asString()).isEqualTo(Long.toString(item));
        assertThat(structured(call(other, "list_practice_cases", "{}"))
                        .path("cases")
                        .size())
                .isZero();
        var planRequest = mapper.writeValueAsString(Map.of("caseRef", ref, "practiceVersionIds", List.of(version)));
        var plan = privateResult("plan_practice_comparison", planRequest);
        assertThat(plan.has("estimatedCost")).isTrue();
        assertThat(plan.path("currency").asString()).isEqualTo("USD");
        assertThat(plan.path("versions").path(0).path("practiceVersionId").asString())
                .isEqualTo(version);
        assertThat(savedTrials()).isZero();

        var start = mapper.writeValueAsString(
                Map.of("caseRef", ref, "practiceVersionIds", List.of(version), "requestKey", UUID.randomUUID()));
        var started = privateResult("start_practice_comparison", start);
        assertThat(privateResult("start_practice_comparison", start)).isEqualTo(started);
        assertThat(savedTrials()).isOne();
        assertThat(started.path("trialIds").size()).isOne();
        var read = mapper.writeValueAsString(
                Map.of("comparisonId", started.path("comparisonId").asString()));
        assertThat(privateResult("get_practice_comparison", read)).isEqualTo(started);

        var delete = mapper.writeValueAsString(Map.of("caseRef", ref));
        unknownTo(other, "plan_practice_comparison", planRequest);
        unknownTo(other, "start_practice_comparison", start);
        unknownTo(other, "get_practice_comparison", read);
        unknownTo(other, "delete_practice_case", delete);
        assertThat(privateResult("delete_practice_case", delete).path("deleted").asBoolean())
                .isTrue();
        assertThat(privateResult("list_practice_cases", "{}").path("cases").size())
                .isZero();
        unknownTo(writeToken, "get_practice_comparison", read);
        unknownTo(writeToken, "delete_practice_case", delete);
        assertThat(savedTrials()).isZero();
    }

    private long savedTrials() {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT count(saved_case_id) FROM review WHERE workspace_id=? AND requested_by_id=?",
                        Long.class,
                        workspace(course),
                        accountId));
    }

    private JsonNode privateResult(String tool, String arguments) {
        var result = call(writeToken, tool, arguments);
        assertThat(result.toString()).doesNotContain("private-expected-answer", "Return the cup");
        return structured(result);
    }

    private void unknownTo(String token, String tool, String arguments) {
        var result = call(token, tool, arguments);
        var problem = result.path("_meta").path("build.hephaestus/problem");
        assertThat(problem.path("type").asString()).as(result.toString()).isEqualTo("about:blank");
        assertThat(problem.path("status").asInt()).as(result.toString()).isEqualTo(404);
        assertThat(result.toString()).doesNotContain("private-expected-answer", "Return the cup");
    }

    private String anotherAdmin(UUID team) {
        var login = flow.signIn("mcp-other-" + UUID.randomUUID().toString().substring(0, 8));
        long otherId = McpAuthorizationFlow.accountId(login);
        var membership = new Membership();
        membership.setWorkspace(course.workspace());
        membership.setId(new Membership.Id(workspace(course), otherId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.save(membership);
        member(course, team, otherId);
        return flow.connect(login, course.workspace().getWorkspaceSlug(), "practices:read practices:write")
                .accessToken();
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

    private JsonNode call(String token, String tool, String arguments) {
        return Objects.requireNonNull(
                        flow.callTool(token, course.workspace().getWorkspaceSlug(), request(tool, arguments))
                                .expectStatus()
                                .isOk()
                                .expectBody(JsonNode.class)
                                .returnResult()
                                .getResponseBody())
                .path("result");
    }

    private static String request(String tool, String arguments) {
        return """
                {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "%s", "arguments": %s}}
                """.formatted(tool, arguments);
    }

    private static String setArguments(UUID team, String... slugs) {
        return "{\"teamId\": \"" + team + "\", \"practiceSlugs\": ["
                + Arrays.stream(slugs).map(slug -> "\"" + slug + "\"").collect(Collectors.joining(", "))
                + "]}";
    }

    private static String removeArguments(UUID team) {
        return "{\"teamId\": \"" + team + "\"}";
    }

    private static JsonNode structured(JsonNode result) {
        assertThat(result.path("isError").asBoolean(true)).as(result.toString()).isFalse();
        return result.path("structuredContent");
    }

    private static UUID setupId(JsonNode set) {
        return UUID.fromString(set.path("setupId").asString());
    }

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asString();
    }

    /** Every setup that the team was offered, oldest first. */
    private List<@Nullable UUID> setupsOf(UUID team) {
        return jdbc.sql("SELECT s.id FROM review_setup_team t JOIN review_setup s ON s.id = t.setup_id"
                        + " WHERE t.team_id = :team ORDER BY s.created_at, s.id")
                .param("team", team)
                .query(UUID.class)
                .list();
    }

    private List<@Nullable UUID> standing(UUID team) {
        return jdbc.sql("SELECT s.id FROM review_setup_team t JOIN review_setup s ON s.id = t.setup_id"
                        + " WHERE t.team_id = :team AND s.removed_at IS NULL")
                .param("team", team)
                .query(UUID.class)
                .list();
    }

    /** The team's configuration audit rows, oldest first. */
    private List<Map<String, @Nullable Object>> audit(UUID team) {
        return jdbc.sql("SELECT action, mcp_client_grant_id, old_value, new_value"
                        + " FROM config_audit_event WHERE entity_type = 'TEAM_PROJECT' AND entity_id = :team"
                        + " ORDER BY occurred_at, id")
                .param("team", team.toString())
                .query()
                .listOfRows();
    }

    private UUID grantOf(String token) {
        String session = McpAuthorizationFlow.payload(token).path("sid").asString();
        return jdbc.sql("SELECT id FROM mcp_client_grant WHERE client_session_id = :session")
                .param("session", UUID.fromString(session))
                .query(UUID.class)
                .single();
    }

    /** A tool class of the practices module, which is not visible from this package. */
    private static Class<?> tool(String simpleName) {
        try {
            return Class.forName(simpleName);
        } catch (ClassNotFoundException missing) {
            throw new AssertionError(missing);
        }
    }

    private static final String NO_SETUP = "{\"reviewSetupId\":null,\"practiceIds\":null}";

    private static String snapshot(UUID setup, long practice) {
        return "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d]}".formatted(setup, practice);
    }

    /** What an admin does in Practice setup to stop a practice: reviewed by nobody. */
    private void stop(long practice) {
        var board = DefinitionTestFixtures.teamBoard();
        transactions.executeWithoutResult(status -> practiceVersions.append(
                practiceRepository.findById(practice).orElseThrow(),
                new PracticeDefinition(
                        board.name(),
                        board.reviewOn(),
                        board.appliesWhen(),
                        board.about(),
                        board.reads(),
                        new ReviewedBy(ReviewedByKind.NOBODY, null, List.of()),
                        board.criteria(),
                        board.script(),
                        board.scan(),
                        board.lineNotes(),
                        board.guidance(),
                        null),
                course.account().getId()));
    }

    private static List<String> strings(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }

    private long practice(Scenario s) {
        return practice(s, PracticeState.ACTIVE);
    }

    private long practice(Scenario s, PracticeState state) {
        return Objects.requireNonNull(transactions.execute(status -> practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        workspace(s),
                        "team-" + UUID.randomUUID().toString().substring(0, 8),
                        new ItemKind(BOARD),
                        DefinitionTestFixtures.teamBoard(),
                        null,
                        0,
                        s.account().getId(),
                        state,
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

    /** The admin as a member of the team: only a member of an item's team submits a version of it. */
    private void member(Scenario s, UUID team) {
        member(s, team, accountId);
    }

    private void member(Scenario s, UUID team, long account) {
        jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), :workspace, :team, :account, now())")
                .param("workspace", workspace(s))
                .param("team", team)
                .param("account", account)
                .update();
    }

    /** A version of a team item, submitted by the admin as the team's member, as a submission stores it. */
    private void version(Scenario s, long teamItem, int sequence, String submittedAt) {
        jdbc.sql("INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (:id, :workspace, :item, :sequence, :account,"
                        + " CAST(:at AS timestamptz), gen_random_uuid(), 'AVAILABLE', now() + interval '30 days')")
                .param("id", UUID.randomUUID())
                .param("workspace", workspace(s))
                .param("item", teamItem)
                .param("sequence", sequence)
                .param("account", accountId)
                .param("at", submittedAt)
                .update();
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
