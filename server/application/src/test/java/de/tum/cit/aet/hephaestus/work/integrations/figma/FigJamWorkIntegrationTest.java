package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

@WithUser
class FigJamWorkIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String ITEMS = "/workspaces/figjam-work/work/items";
    private static final String DOCUMENT = """
            {"normalizer":"figma-selection/1","elements":[
              {"id":"1:1","kind":"section","parent":null,"name":"First visit"},
              {"id":"1:2","kind":"sticky","parent":"1:1","text":"Show a sample project."},
              {"id":"1:3","kind":"sticky","parent":"1:1","text":"Let visitors skip the tour."}
            ],"limitations":[]}
            """;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private BoardCaptures captures;

    @Autowired
    private SourceOperations evidence;

    @Test
    void shouldAdmitOnlyTheSenderWhenReadingTheSubmittedVersion() {
        var sender = persistUser("testuser");
        var workspace = createWorkspace("figjam-work", "FigJam work", "figjam-work", AccountType.ORG, sender);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        long ws = workspace.getId();
        long mine = accountId(sender);
        long theirs = accountId(peer);
        boards.takesBoardReviews(workspace, true);
        jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", ws);
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id IN (?, ?)", mine, theirs);
        var draft = new BoardCaptures.Draft(
                new ItemKind(ItemKind.CAPTURED_BOARD),
                "figma-selection/1",
                DOCUMENT.getBytes(StandardCharsets.UTF_8),
                "Welcome flow",
                UUID.randomUUID());
        var sent =
                captures.submit(PersonActFixture.self(mine), ws, draft, CapturedExtent.WHOLE_PAGE, UUID.randomUUID());
        String revision = sent.versionId().toString();

        var list = http.get()
                .uri(ITEMS + "?type=figma.board")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult();
        var rows = Objects.requireNonNull(list.getResponseBody()).path("content");
        assertThat(rows.size()).isOne();
        var row = rows.path(0);
        assertThat(row.at("/reference/title").asString()).isEqualTo("Welcome flow");
        assertThat(row.at("/reference/origin/provider").asString()).isEqualTo("FIGMA");
        assertThat(Instant.parse(row.path("lastEventAt").asString())).isEqualTo(sent.capturedAt());
        assertThat(row.path("lastEventKind").asString()).isEqualTo("SUBMITTED");
        String id = row.path("id").asString();
        http.get()
                .uri(ITEMS + "/" + id)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.revision")
                .isEqualTo(revision)
                .jsonPath("$.item.id")
                .isEqualTo(id);
        http.get()
                .uri(ITEMS + "?type=figma.board")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + theirs))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        http.get()
                .uri(ITEMS + "/" + id)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + theirs))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This work is unavailable.");

        var day = sent.capturedAt().atZone(ZoneOffset.UTC).toLocalDate();
        for (var account : List.of(mine, theirs)) {
            var counted = http.get()
                    .uri(ITEMS.replace("/items", "/counts") + "?of=activity&by=type,person&from=" + day + "&to="
                            + day.plusDays(1))
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(JsonNode.class)
                    .returnResult();
            var groups = Objects.requireNonNull(counted.getResponseBody()).path("groups");
            assertThat(groups.size()).isEqualTo(account == mine ? 1 : 0);
            if (account == mine) {
                assertThat(groups.path(0).at("/by/type").asString()).isEqualTo("figma.board");
                assertThat(groups.path(0).at("/by/person").asString()).isEqualTo("member." + mine);
                assertThat(groups.path(0).at("/latest/0/id").asString()).isEqualTo(id);
            }
        }

        var review = new SourceOperations.Access(ws, mine, "review", "board-review", 1, "BOARD");
        var other = new SourceOperations.Access(ws, theirs, "review", "board-review", 1, "BOARD");
        var snapshot = evidence.capture(review, id, revision).orElseThrow();
        assertThat(snapshot.revision()).isEqualTo(revision);
        assertThat(snapshot.accounts()).containsExactly(mine);
        long board = captures.version(PersonActFixture.self(mine), ws, sent.versionId())
                .orElseThrow()
                .boardId();
        assertThat(snapshot.dependencies()).contains(SourceDependencies.boardSender(ws, board, mine));
        var section = snapshot.sections().getFirst();
        assertThat(section.status()).isEqualTo("complete");
        assertThat(section.entries().getFirst().text()).contains("First visit", "Show a sample project.");
        assertThat(evidence.permits(review, id, revision, snapshot.dependencies()))
                .isTrue();
        assertThat(evidence.capture(other, id, revision)).isEmpty();
        assertThat(evidence.permits(other, id, revision, snapshot.dependencies()))
                .isFalse();
        boards.takesBoardReviews(workspace, false);
        assertThat(evidence.permits(review, id, revision, snapshot.dependencies()))
                .isFalse();
    }

    @Test
    void shouldListCountAndOpenOnlyTheReadersOwnBoards() throws Exception {
        var sender = persistUser("testuser");
        var workspace = createWorkspace("figjam-work", "FigJam work", "figjam-work", AccountType.ORG, sender);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        long mine = accountId(sender);
        long theirs = accountId(peer);
        long shared = BoardRows.board(workspace.getId());
        long journey = boards.item(workspace, shared);
        long other = BoardRows.board(workspace.getId());
        long cups = boards.item(workspace, other);
        boards.expire(boards.version(workspace, shared, mine, "Expired"));
        var first = boards.version(workspace, shared, mine, "First sketch");
        boards.version(workspace, other, mine, "Return cups & lids");
        var newest = boards.versionOf(
                workspace,
                shared,
                mine,
                new ClassPathResource("board-review/figma-v1.json").getContentAsString(StandardCharsets.UTF_8));
        // The other member's newer submission of the same board must not show anywhere.
        boards.version(workspace, shared, theirs, "Peer only");

        var all = figma(mine, "/boards", 200);
        assertThat(ids(all)).containsExactly(Long.toString(journey), Long.toString(cups));
        assertThat(all.at("/content/0/submissions").asInt()).isEqualTo(2);
        assertThat(all.at("/content/0/sections").asInt()).isEqualTo(1);
        assertThat(all.at("/content/0/stickies").asInt()).isEqualTo(1);
        assertThat(all.at("/content/1/reference/title").asString()).isEqualTo("Return cups & lids");
        var page = figma(mine, "/boards?size=1", 200);
        assertThat(ids(page)).containsExactly(Long.toString(journey));
        var rest =
                figma(mine, "/boards?size=1&cursor=" + page.path("nextCursor").asString(), 200);
        assertThat(ids(rest)).containsExactly(Long.toString(cups));
        assertThat(rest.path("nextCursor").isMissingNode()
                        || rest.path("nextCursor").isNull())
                .isTrue();

        var numbers = figma(mine, "/insights", 200);
        assertThat(numbers.at("/boards/count").asInt()).isEqualTo(2);
        assertThat(numbers.path("submissions").asInt()).isEqualTo(3);
        assertThat(numbers.path("stickies").asInt()).isEqualTo(2);
        assertThat(numbers.path("days")
                        .valueStream()
                        .mapToInt(day -> day.path("submissions").asInt())
                        .sum())
                .isEqualTo(3);
        for (var day : numbers.path("days"))
            assertThat(ids(figma(mine, "/boards?" + day.at("/boards/query").asString(), 200)))
                    .hasSize(day.at("/boards/count").asInt());
        var today = LocalDate.now(ZoneOffset.UTC);
        // The title keeps its reserved character in the query that a number hands out.
        var named = figma(
                mine, "/insights?q={q}&from=" + today.minusDays(3) + "&to=" + today.plusDays(1), 200, "Cups & LIDS");
        assertThat(named.at("/boards/count").asInt()).isEqualTo(1);
        assertThat(named.at("/boards/before/count").asInt()).isZero();
        assertThat(ids(figma(mine, "/boards?" + named.at("/boards/query").asString(), 200)))
                .containsExactly(Long.toString(cups));
        assertThat(ids(figma(mine, "/boards?" + named.at("/boards/before/query").asString(), 200)))
                .isEmpty();

        var opened = figma(mine, "/boards/" + journey, 200);
        assertThat(opened.at("/work/revision").asString()).isEqualTo(newest.toString());
        var board = opened.path("board");
        assertThat(board.path("submissions")
                        .valueStream()
                        .map(row -> row.path("revision").asString())
                        .toList())
                .containsExactly(newest.toString(), first.toString());
        assertThat(board.path("nodes")
                        .valueStream()
                        .map(node -> node.path("kind").asString())
                        .toList())
                .containsExactly("SECTION", "TABLE", "NOTE", "NOTE", "CONNECTOR", "CONNECTOR", "NOTE");
        assertThat(board.at("/nodes/1/parentId").asString()).isEqualTo("10:1");
        assertThat(board.at("/nodes/1/cells").size()).isEqualTo(9);
        assertThat(board.at("/nodes/1/cells/4/text").asString()).isEqualTo("Refunds arrive the same day");
        assertThat(board.at("/nodes/4/from/elementId").asString()).isEqualTo("10:3");
        assertThat(board.at("/nodes/5/to/kind").asString()).isEqualTo("FREE");
        assertThat(board.path("leftOut")
                        .valueStream()
                        .map(left -> left.path("reason").asString())
                        .toList())
                .containsExactly("HIDDEN", "NOT_CAPTURED");

        var peers = figma(theirs, "/insights", 200);
        assertThat(peers.at("/boards/count").asInt()).isEqualTo(1);
        assertThat(peers.path("submissions").asInt()).isEqualTo(1);
        assertThat(figma(theirs, "/boards/" + journey, 200)
                        .at("/board/submissions")
                        .size())
                .isEqualTo(1);
        figma(theirs, "/boards/" + cups, 404);

        // The work of all tools counts a board on each day of a submission, and only for its sender.
        String period = "?of=activity&from=" + today.minusDays(3) + "&to=" + today.plusDays(1);
        var counted = work(mine, "/counts" + period + "&by=type");
        assertThat(counted.at("/groups/0/by/type").asString()).isEqualTo("figma.board");
        assertThat(counted.at("/groups/0/count").asInt()).isEqualTo(2);
        assertThat(counted.path("groups").size()).isEqualTo(1);
        assertThat(ids(work(mine, "/items" + period + "&type=figma.board")))
                .containsExactlyInAnyOrder(Long.toString(journey), Long.toString(cups));
        assertThat(work(mine, "/counts" + period + "&by=person")
                        .at("/groups/0/by/person")
                        .asString())
                .isEqualTo("member." + mine);
        assertThat(work(theirs, "/counts" + period + "&by=type")
                        .at("/groups/0/count")
                        .asInt())
                .isEqualTo(1);
        assertThat(ids(work(theirs, "/items" + period + "&type=figma.board"))).containsExactly(Long.toString(journey));

        for (var refused : List.of(
                "/boards?person=me",
                "/boards?q=",
                "/boards?q=a&q=b",
                "/boards?size=51",
                "/boards?cursor=x",
                "/boards?from=1969-12-31",
                "/boards?from=2026-12-02&to=2026-12-02",
                "/insights?cursor=x")) figma(mine, refused, 400);
    }

    private JsonNode figma(long account, String path, int status, Object... values) {
        // A query that the server hands out is encoded, and the client must not encode it again.
        var address = values.length == 0
                ? URI.create("/workspaces/figjam-work/work/figma" + path)
                : UriComponentsBuilder.fromUriString("/workspaces/figjam-work/work/figma" + path)
                        .encode()
                        .buildAndExpand(values)
                        .toUri();
        return Objects.requireNonNull(http.get()
                // Appended as text: the address of the server can have a path of its own.
                .uri(builder -> URI.create(builder.build().toString().replaceAll("/$", "") + address))
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private JsonNode work(long account, String path) {
        return Objects.requireNonNull(http.get()
                .uri(builder -> URI.create(
                        builder.build().toString().replaceAll("/$", "") + "/workspaces/figjam-work/work" + path))
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private static List<String> ids(JsonNode page) {
        return page.path("content")
                .valueStream()
                .map(row -> row.path("id").asString())
                .toList();
    }
}
