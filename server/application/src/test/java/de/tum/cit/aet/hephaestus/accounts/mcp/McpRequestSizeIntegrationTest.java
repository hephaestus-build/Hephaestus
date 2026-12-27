package de.tum.cit.aet.hephaestus.accounts.mcp;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Flux;

/** The size limit of a request to the workspace MCP endpoint, over real HTTP. */
class McpRequestSizeIntegrationTest extends RealAuthIntegrationTest {

    private static final int LIMIT = McpRequestSizeFilter.MAX_BODY_BYTES;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private MembershipRepository membershipRepository;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private long accountId;
    private String slug;
    private String cookie;
    private String accessToken;

    @BeforeEach
    void connectAnAdminsClient() {
        var flow = new McpAuthorizationFlow(webTestClient, cookieName);
        slug = "mcp-size-" + UUID.randomUUID().toString().substring(0, 8);
        accountId = Objects.requireNonNull(
                accountRepository.save(new Account("MCP request size")).getId());
        Instant now = Instant.now();
        cookie = jwtIssuer
                .issue(accountId, TokenConstraints.session(now.plus(Duration.ofHours(1)), now), null)
                .value();
        joinAsAdmin(slug);
        accessToken = flow.connect(cookie, slug).accessToken();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseABodyOverTheLimitWithAProblemWhenTheLengthIsDeclaredOrNot(boolean declared) {
        send(slug, paddedTo(LIMIT + 1, largestFolder()), declared)
                .expectStatus()
                .isEqualTo(HttpStatus.CONTENT_TOO_LARGE)
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(413)
                .jsonPath("$.detail")
                .isEqualTo("The request body is larger than " + LIMIT + " bytes."
                        + " The largest practice fits when the client escapes only the characters that JSON requires.");
    }

    /** The folder is the largest that a practice may have, with each byte in the longest form that JSON requires. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReachTheToolWithTheLargestFolderInABodyAtTheLimit(boolean declared) {
        send(slug, paddedTo(LIMIT, largestFolder()), declared)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.isError")
                .isEqualTo(false)
                // The check of the sizes comes first, so this problem says that the folder is not too large.
                .jsonPath("$.result.structuredContent.problems[0].code")
                .isEqualTo("FRONT_MATTER_MISSING");
    }

    /**
     * A client token for one workspace passes Spring Security and the workspace filter at another workspace of the same
     * admin. Only the grant guard refuses it, so this answer shows that the guard runs before the size limit.
     */
    @Test
    void shouldCheckTheGrantBeforeTheSize() {
        String other = slug + "-o";
        joinAsAdmin(other);

        send(other, paddedTo(LIMIT + 1, largestFolder()), true)
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldNotLimitAnotherAddressOfTheWorkspace() {
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/practices/any-practice/file-check", slug)
                .header(HttpHeaders.COOKIE, cookieName + "=" + cookie, "__Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(paddedTo(LIMIT + 1, "{\"files\": {\"practice.md\": \"x\"}}"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private void joinAsAdmin(String workspaceSlug) {
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(workspaceSlug);
        workspace.setDisplayName("MCP request size");
        workspace.setAccountLogin(workspaceSlug + "-org");
        workspace.setAccountType(AccountType.ORG);
        workspace.setRepositorySelection(RepositorySelection.ALL);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaceRepository, jdbc, workspace);
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        membershipRepository.save(membership);
    }

    private WebTestClient.ResponseSpec send(String workspaceSlug, byte[] body, boolean declared) {
        var request = webTestClient
                .post()
                .uri("/workspaces/{slug}/mcp", workspaceSlug)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM);
        if (declared) {
            return request.bodyValue(body).exchange();
        }
        // A body of several buffers has no length to declare, so the client sends it chunked.
        int half = body.length / 2;
        Flux<DataBuffer> buffers = Flux.just(
                DefaultDataBufferFactory.sharedInstance.wrap(Arrays.copyOfRange(body, 0, half)),
                DefaultDataBufferFactory.sharedInstance.wrap(Arrays.copyOfRange(body, half, body.length)));
        return request.body(BodyInserters.fromDataBuffers(buffers)).exchange();
    }

    /** A call with files of 768 KiB in total, the limit of a practice. JSON requires two bytes for a quote. */
    private static String largestFolder() {
        String file = "\\\"".repeat(384 * 1024);
        return """
                {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "check_practice_files",
                 "arguments": {"slug": "any-practice", "files": {"practice.md": "%s", "script.ts": "%s"}}}}
                """.formatted(file, file);
    }

    /** The JSON with spaces after it, so that it has exactly this many bytes. */
    private static byte[] paddedTo(int size, String json) {
        byte[] content = json.getBytes(StandardCharsets.UTF_8);
        byte[] padded = Arrays.copyOf(content, size);
        Arrays.fill(padded, content.length, size, (byte) ' ');
        return padded;
    }
}
