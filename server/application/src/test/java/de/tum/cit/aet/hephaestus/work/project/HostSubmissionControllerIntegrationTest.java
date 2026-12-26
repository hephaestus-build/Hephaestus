package de.tum.cit.aet.hephaestus.work.project;

import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.problem;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionPreviewDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmittedVersionDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectRows;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSessionDTO;
import java.io.IOException;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * An editor host previews and submits work for one team project of its session, under the workspace of the team
 * (ADR 0175): the host chain's rules hold on both routes, the project is named by its team project id only, and a
 * request key stores one version.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class HostSubmissionControllerIntegrationTest extends RealAuthIntegrationTest {

    private static final String DOCS = "https://docs.hephaestus.build/contributor/api-error-handling#";

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TeamSubmissions submissions;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;
    private TeamProjectRows rows;
    private String cookie;
    private long member;
    private Workspace course;
    private UUID team;
    private HostSessionDTO session;
    private byte[] document;

    @BeforeEach
    void setUp() throws IOException {
        host = new HostSessionClient(http, cookieName);
        rows = new TeamProjectRows(jdbc);
        cookie = host.signIn("host-submitter");
        member = McpAuthorizationFlow.accountId(cookie);
        course = workspace();
        memberships.createMembership(course, member, WorkspaceRole.MEMBER);
        team = rows.team(id(course), "Cup return", member);
        session = host.pair(cookie);
        document = new ClassPathResource("team-review/figma-v1.json").getContentAsByteArray();
    }

    @Test
    void shouldPreviewWithoutWritingAndStoreOneVersionWhenAMemberSubmitsTwiceWithOneKey() {
        UUID key = UUID.randomUUID();
        var expectedPreview = HostSubmissionPreviewDTO.from(submissions.preview(
                new TeamSubmissions.Sender(id(course), team, member),
                new TeamSubmissions.Draft(
                        null,
                        new ItemKind("team.board"),
                        "figma-selection/1",
                        document,
                        "Cup return",
                        new TeamSubmissions.Note("Why we changed the map", true),
                        null,
                        null)));

        var preview = post(path(team, "previews"), draft())
                .expectStatus()
                .isOk()
                .expectBody(HostSubmissionPreviewDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(preview).isEqualTo(expectedPreview);
        assertNoSubmissionRows();

        var first = submitted(submission(key), HttpStatus.CREATED);
        var replay = submitted(submission(key), HttpStatus.OK);

        var stored = jdbc.queryForMap(
                "SELECT v.id, v.item_id, v.sequence_number, v.submitted_by, v.submitted_at, v.expires_at, v.title,"
                        + " v.state, i.team_id, i.kind FROM team_item_version v"
                        + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                        + " WHERE v.workspace_id = ? AND v.request_key = ?",
                id(course),
                key);
        var version = new HostSubmittedVersionDTO(
                column(stored, "item_id", Long.class),
                column(stored, "id", UUID.class),
                column(stored, "sequence_number", Integer.class),
                true,
                column(stored, "submitted_at", Timestamp.class).toInstant(),
                column(stored, "expires_at", Timestamp.class).toInstant(),
                null);
        assertThat(first).isEqualTo(version);
        assertThat(replay)
                .isEqualTo(new HostSubmittedVersionDTO(
                        version.itemId(),
                        version.versionId(),
                        1,
                        false,
                        version.submittedAt(),
                        version.expiresAt(),
                        null));
        assertThat(stored)
                .containsEntry("sequence_number", 1)
                .containsEntry("submitted_by", member)
                .containsEntry("title", "Cup return")
                .containsEntry("state", "AVAILABLE")
                .containsEntry("team_id", team)
                .containsEntry("kind", "team.board");
        assertThat(jdbc.queryForMap(
                        "SELECT entry_route, content, live_link FROM team_snapshot WHERE workspace_id = ? AND version_id = ?",
                        id(course),
                        version.versionId()))
                .containsEntry("entry_route", "PLUGIN_CAPTURE")
                .containsEntry("live_link", null)
                .satisfies(
                        snapshot -> assertThat((byte[]) snapshot.get("content")).containsExactly(document));
        assertThat(count("SELECT count(*) FROM team_item_version WHERE workspace_id = ?", id(course)))
                .isOne();
    }

    @Test
    void shouldRefuseATeamProjectThatTheMemberDoesNotBelongToLikeAnUnknownOne() {
        UUID notMine = rows.team(id(course), "Not mine");
        var other = workspace();
        memberships.createMembership(other, member, WorkspaceRole.MEMBER);
        UUID elsewhere = rows.team(id(other), "Elsewhere", member);

        for (String uri : List.of(
                path(notMine, "submissions"),
                path(UUID.randomUUID(), "submissions"),
                // A team of the member under the slug of another workspace.
                "/workspaces/" + course.getWorkspaceSlug() + "/host/teams/" + elsewhere + "/submissions")) {
            assertThat(refusal(post(uri, submission(UUID.randomUUID())), HttpStatus.NOT_FOUND))
                    .as(uri)
                    .isEqualTo(unknownTeam());
        }
        assertThat(refusal(post(path(notMine, "previews"), draft()), HttpStatus.NOT_FOUND))
                .isEqualTo(unknownTeam());
        assertNoSubmissionRows();
        assertThat(count("SELECT count(*) FROM team_item WHERE workspace_id = ?", id(other)))
                .isZero();
    }

    @Test
    void shouldAnswerUnknownTeamWhenThePathNamesTheProvidersTeamIdInsteadOfTheTeamProjectId() {
        for (String providerTeam : List.of("1234567890123456789", "team:1234567890")) {
            String uri = "/workspaces/" + course.getWorkspaceSlug() + "/host/teams/" + providerTeam;
            assertThat(refusal(post(uri + "/submissions", submission(UUID.randomUUID())), HttpStatus.NOT_FOUND))
                    .as(providerTeam)
                    .isEqualTo(unknownTeam());
            assertThat(refusal(post(uri + "/previews", draft()), HttpStatus.NOT_FOUND))
                    .as(providerTeam)
                    .isEqualTo(unknownTeam());
        }
        assertNoSubmissionRows();
    }

    @Test
    void shouldAnswerUnknownItemApartFromUnknownTeamWhenTheItemIsOfAnotherTeam() {
        UUID otherTeam = rows.team(id(course), "Another board", member);
        long otherItem = rows.item(id(course), otherTeam);
        var body = submission(UUID.randomUUID());
        body.put("itemId", otherItem);
        var unknown = submission(UUID.randomUUID());
        unknown.put("itemId", Long.MAX_VALUE);

        var refused = refusal(post(path(team, "submissions"), body), HttpStatus.NOT_FOUND);

        assertThat(refused)
                .isEqualTo(expected(
                        HttpStatus.NOT_FOUND, "unknown-item", "This team item does not exist.", "ITEM_UNAVAILABLE"));
        assertThat(refused).isNotEqualTo(unknownTeam());
        assertThat(refusal(post(path(team, "submissions"), unknown), HttpStatus.NOT_FOUND))
                .isEqualTo(refused);
        assertThat(jdbc.queryForList("SELECT id FROM team_item WHERE workspace_id = ?", Long.class, id(course)))
                .containsExactly(otherItem);
        assertThat(count("SELECT count(*) FROM team_item_version WHERE workspace_id = ?", id(course)))
                .isZero();
    }

    @Test
    void shouldRefuseAnItemKindThatTheFigmaPluginDoesNotCapture() {
        var body = submission(UUID.randomUUID());
        body.put("kind", "team.model");

        var refused = refusal(post(path(team, "submissions"), body), HttpStatus.UNPROCESSABLE_CONTENT);

        assertThat(refused)
                .isEqualTo(expected(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "unsupported-kind",
                        "Hephaestus cannot read this work for this kind of item.",
                        "UNSUPPORTED_KIND"));
        assertThat(refusal(post(path(team, "previews"), body), HttpStatus.UNPROCESSABLE_CONTENT))
                .isEqualTo(refused);
        assertNoSubmissionRows();
    }

    @Test
    void shouldRefuseARequestKeyThatAlreadySubmittedAnotherDraft() {
        UUID key = UUID.randomUUID();
        var first = submitted(submission(key), HttpStatus.CREATED);
        var other = submission(key);
        other.put("title", "A different draft");

        var refused = refusal(post(path(team, "submissions"), other), HttpStatus.CONFLICT);

        assertThat(refused)
                .isEqualTo(expected(
                        HttpStatus.CONFLICT,
                        "request-key-reused",
                        "This request already submitted other work.",
                        "REQUEST_KEY_REUSED"));
        assertThat(jdbc.queryForList(
                        "SELECT id FROM team_item_version WHERE workspace_id = ? AND request_key = ?",
                        UUID.class,
                        id(course),
                        key))
                .containsExactly(first.versionId());
        assertThat(jdbc.queryForObject(
                        "SELECT title FROM team_item_version WHERE workspace_id = ? AND id = ?",
                        String.class,
                        id(course),
                        first.versionId()))
                .isEqualTo("Cup return");
        assertThat(count("SELECT count(*) FROM team_snapshot WHERE workspace_id = ?", id(course)))
                .isOne();
    }

    // Not base64, so only the length check before decoding answers TOO_LARGE; decoding would answer INVALID_INPUT.
    @Test
    void shouldRefuseADocumentOverTheLimitBeforeItIsDecoded() {
        var body = submission(UUID.randomUUID());
        body.put("document", "!".repeat(4 * ((TeamSubmissions.MAX_DOCUMENT_BYTES + 2) / 3) + 4));

        var refused = refusal(post(path(team, "submissions"), body), HttpStatus.UNPROCESSABLE_CONTENT);

        assertThat(refused).isEqualTo(tooLarge());
        assertNoSubmissionRows();
    }

    // The excess is in the title, which the controller would refuse as invalid-input: only the size of the body,
    // checked before anything reads it, answers TOO_LARGE. The title has no word characters, so a failed exchange
    // that the client logs passes the credential mask quickly.
    @Test
    void shouldRefuseABodyOverTheLimitOnBothRoutesBeforeItIsRead() {
        for (var route : List.of("previews", "submissions")) {
            var body = "previews".equals(route) ? draft() : submission(UUID.randomUUID());
            body.put("title", "!".repeat((int) HostSubmissionHttpConfiguration.MAX_BODY_BYTES));

            assertThat(refusal(post(path(team, route), body), HttpStatus.UNPROCESSABLE_CONTENT))
                    .isEqualTo(tooLarge());
        }
        assertNoSubmissionRows();
    }

    @Test
    void shouldRefuseALiveLinkOutsideFigmaAndKeepAFigmaLink() {
        var body = submission(UUID.randomUUID());
        body.put("liveLink", "https://figma.com.evil.example/board/x");

        assertThat(refusal(post(path(team, "submissions"), body), HttpStatus.BAD_REQUEST))
                .isEqualTo(expected(
                        HttpStatus.BAD_REQUEST, "invalid-input", "This submission is not valid.", "INVALID_INPUT"));
        assertNoSubmissionRows();

        String link = "https://www.figma.com/board/abc?node-id=1-2";
        body.put("liveLink", link);
        var version = submitted(body, HttpStatus.CREATED);
        assertThat(jdbc.queryForObject(
                        "SELECT live_link FROM team_snapshot WHERE workspace_id = ? AND version_id = ?",
                        String.class,
                        id(course),
                        version.versionId()))
                .isEqualTo(link);
    }

    /** An editor that cannot tell leaves the extent out. It cannot send the value that a review reads then. */
    @Test
    void shouldStoreTheExtentThatTheEditorSendsAndRefuseAnyOtherWord() {
        for (Object word : List.of("NOT_KNOWN", "whole_page", 0)) {
            var body = submission(UUID.randomUUID());
            body.put("extent", word);
            for (var route : List.of("previews", "submissions"))
                assertThat(refusal(post(path(team, route), body), HttpStatus.BAD_REQUEST))
                        .as(route + " " + word)
                        .containsEntry("status", 400);
        }
        assertNoSubmissionRows();

        var body = submission(UUID.randomUUID());
        body.put("extent", "PART_OF_PAGE");
        var version = submitted(body, HttpStatus.CREATED);
        assertThat(jdbc.queryForObject(
                        "SELECT extent FROM team_item_version WHERE workspace_id = ? AND id = ?",
                        String.class,
                        id(course),
                        version.versionId()))
                .isEqualTo("PART_OF_PAGE");
    }

    @Test
    void shouldRefuseASubmissionThatCarriesTheSessionCookie() {
        var refused = problem(
                http.post()
                        .uri(path(team, "submissions"))
                        .cookie(cookieName, cookie)
                        .headers(h -> h.setBearerAuth(session.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(submission(UUID.randomUUID()))
                        .exchange(),
                HttpStatus.BAD_REQUEST);

        assertThat(refused)
                .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
        assertNoSubmissionRows();
    }

    @Test
    void shouldAnswerAPreflightFromThePluginsOriginAndLetItReadRetryAfter() {
        for (String route : List.of("previews", "submissions")) {
            http.options()
                    .uri(path(team, route))
                    .header(HttpHeaders.ORIGIN, "null")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                    .expectHeader()
                    .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)
                    .expectBody(Void.class);
        }
        http.post()
                .uri(path(team, "previews"))
                .header(HttpHeaders.ORIGIN, "null")
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(draft())
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER)
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseBothRoutesOnceTheSessionIsRevoked() {
        submitted(submission(UUID.randomUUID()), HttpStatus.CREATED);
        http.delete()
                .uri("/user/sessions/{id}", sessionId(session))
                .headers(h -> h.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        for (var response : List.of(
                post(path(team, "submissions"), submission(UUID.randomUUID())),
                post(path(team, "previews"), draft()))) {
            assertThat(problem(response, HttpStatus.UNAUTHORIZED))
                    .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        }
        assertThat(count("SELECT count(*) FROM team_item_version WHERE workspace_id = ?", id(course)))
                .isOne();
    }

    private Workspace workspace() {
        var workspace = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                WorkspaceTestFixtures.activeWorkspace(
                        "submit-" + UUID.randomUUID().toString().substring(0, 8)));
        rows.teamMentoring(id(workspace), true);
        return workspace;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private String path(Object teamProjectId, String route) {
        return "/workspaces/" + course.getWorkspaceSlug() + "/host/teams/" + teamProjectId + "/" + route;
    }

    private Map<String, Object> draft() {
        return new HashMap<>(Map.of(
                "kind", "team.board",
                "normalizer", "figma-selection/1",
                "document", Base64.getEncoder().encodeToString(document),
                "title", "Cup return",
                "note", Map.of("text", "Why we changed the map", "sharedWithReview", true)));
    }

    private Map<String, Object> submission(UUID key) {
        var body = draft();
        body.put("requestKey", key);
        return body;
    }

    private WebTestClient.ResponseSpec post(String uri, Map<String, Object> body) {
        return http.post()
                .uri(uri)
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private HostSubmittedVersionDTO submitted(Map<String, Object> body, HttpStatus status) {
        return Objects.requireNonNull(post(path(team, "submissions"), body)
                .expectStatus()
                .isEqualTo(status)
                .expectBody(HostSubmittedVersionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** The problem without its per-request reference and instance, which differ by design. */
    private static Map<String, @Nullable Object> refusal(WebTestClient.ResponseSpec response, HttpStatus status) {
        Map<String, @Nullable Object> body = new HashMap<>(problem(response, status));
        body.remove(RequestReference.PROPERTY);
        body.remove("instance");
        return body;
    }

    private static Map<String, @Nullable Object> expected(
            HttpStatus status, String slug, String detail, String reason) {
        return Map.of(
                "status",
                status.value(),
                "type",
                DOCS + slug,
                "title",
                status.getReasonPhrase(),
                "detail",
                detail,
                "reason",
                reason);
    }

    private static Map<String, @Nullable Object> tooLarge() {
        Map<String, @Nullable Object> tooLarge = new HashMap<>(expected(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "document-refused",
                "Hephaestus cannot read this document.",
                "DOCUMENT_REFUSED"));
        tooLarge.put("refusal", "TOO_LARGE");
        return tooLarge;
    }

    private static Map<String, @Nullable Object> unknownTeam() {
        return expected(HttpStatus.NOT_FOUND, "unknown-team", "This team project does not exist.", "UNAVAILABLE");
    }

    private UUID sessionId(HostSessionDTO tokens) {
        return UUID.fromString(
                McpAuthorizationFlow.payload(tokens.accessToken()).path("sid").asString());
    }

    private static <T> T column(Map<String, @Nullable Object> row, String name, Class<T> type) {
        return type.cast(Objects.requireNonNull(row.get(name), name));
    }

    private void assertNoSubmissionRows() {
        long workspace = id(course);
        for (String table : List.of("team_item", "team_item_version", "team_snapshot", "team_element")) {
            assertThat(count("SELECT count(*) FROM " + table + " WHERE workspace_id = ?", workspace))
                    .as(table)
                    .isZero();
        }
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}
