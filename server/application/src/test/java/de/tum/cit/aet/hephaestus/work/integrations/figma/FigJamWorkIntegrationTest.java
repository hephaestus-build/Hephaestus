package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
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
}
