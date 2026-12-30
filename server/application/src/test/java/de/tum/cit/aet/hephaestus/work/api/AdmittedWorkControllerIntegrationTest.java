package de.tum.cit.aet.hephaestus.work.api;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

@WithUser
class AdmittedWorkControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient http;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private ItemIndexService index;

    private static final String ITEMS = "/workspaces/{workspaceSlug}/work/items";

    @Test
    void shouldShowOnlyTheReadersOwnLiveSubmissionEvenOnASharedBoard() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("work-list", "Work list", "work-list", AccountType.ORG, user);
        var other = createWorkspace("work-other", "Other work", "work-other", AccountType.ORG, user);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        long mine = accountId(user);
        long theirs = accountId(peer);
        long shared = BoardRows.board(workspace.getId());
        var version = boards.version(workspace, shared, mine, "My copy");
        var id = item(workspace, shared);
        boards.version(workspace, shared, theirs, "Another copy");
        long privateBoard = BoardRows.board(workspace.getId());
        boards.version(workspace, privateBoard, theirs, "Private");
        var hidden = item(workspace, privateBoard);
        get(http, workspace, "?type=figma.board&size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(id)
                .jsonPath("$.content[0].reference.title")
                .isEqualTo("My copy")
                .jsonPath("$.content[0].lastEventKind")
                .isEqualTo("SUBMITTED")
                .jsonPath("$.nextCursor")
                .doesNotExist();
        get(http, workspace, "/" + id)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.revision")
                .isEqualTo(version.toString())
                .jsonPath("$.item.reference.title")
                .isEqualTo("My copy")
                .jsonPath("$.relations")
                .isEmpty();
        unavailable(workspace, hidden);
        unavailable(other, id);
        boards.expire(version);
        unavailable(workspace, id);
        get(http, workspace, "?type=figma.board")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
    }

    @Test
    void shouldReadManySubmissionsWithTheSameStatementCountAsOne() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("work-budget", "Work budget", "work-budget", AccountType.ORG, user);
        var account = accountId(user);
        submit(workspace, account);
        var one = requests.measure(
                http,
                client -> get(client, workspace, "?type=figma.board")
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(1));
        for (int i = 1; i < 20; i++) submit(workspace, account);
        var many = requests.measure(
                http,
                client -> get(client, workspace, "?type=figma.board")
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(20));
        assertThat(many.statements()).isEqualTo(one.statements());
        assertThat(plans.fullScans(many.sql())).isEmpty();
    }

    @Test
    void shouldRejectInvalidPageInputsAndTreatInvalidIdentifiersAsMissing() {
        var workspace =
                createWorkspace("work-input", "Work input", "work-input", AccountType.ORG, persistUser("testuser"));
        for (var input : new String[] {"size=0", "size=51", "size=no", "cursor=x", "cursor=" + "a".repeat(300)}) {
            get(http, workspace, "?type=figma.board&" + input)
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        for (var input : new String[] {
            "size=0",
            "size=51",
            "cursor=x",
            "cursor=" + "a".repeat(300),
            "range=custom",
            "range=bad",
            "range=30d&from=2025-01-01T00:00:00Z",
            "own=bad",
            "source=",
            "source=*",
            "source=9999999999999999999",
            "range=custom&from=1900-01-01T00:00:00Z",
            "source=" + "1".repeat(100)
        }) {
            http.get()
                    .uri("/workspaces/{workspaceSlug}/work/activity?" + input, workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        unavailable(workspace, "unknown");
        unavailable(workspace, "9999999999999999999");
    }

    @Test
    void shouldRequireMembershipForEveryWorkRead() {
        var workspace =
                createWorkspace("work-denied", "Other work", "work-denied", AccountType.ORG, persistUser("mentor"));
        var outside = accountId(persistUser("testuser"));
        for (var path : List.of("items", "items/1", "activity", "sources")) {
            http.get()
                    .uri("/workspaces/{workspaceSlug}/work/" + path, workspace.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + outside))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
    }

    private void submit(Workspace workspace, long account) {
        long board = BoardRows.board(workspace.getId());
        boards.version(workspace, board, account);
        item(workspace, board);
    }

    private String item(Workspace workspace, long board) {
        var ref = index.upsert(
                new ItemRegistration(workspace.getId(), new ItemKind(ItemKind.CAPTURED_BOARD), board, null, null));
        return Long.toString(ref.itemId());
    }

    private void unavailable(Workspace workspace, String id) {
        get(http, workspace, "/" + id)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This work is unavailable.");
    }

    private static WebTestClient.ResponseSpec get(WebTestClient client, Workspace workspace, String path) {
        return client.get()
                .uri(ITEMS + path, Objects.requireNonNull(workspace.getWorkspaceSlug()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
