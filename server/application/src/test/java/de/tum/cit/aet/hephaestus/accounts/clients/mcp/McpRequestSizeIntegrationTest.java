package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Flux;

/** The size limit of a request to the workspace MCP endpoint, over real HTTP. */
class McpRequestSizeIntegrationTest extends RealAuthIntegrationTest {

    private static final int LIMIT = McpRequestSizeFilter.MAX_BODY_BYTES;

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
        accessToken =
                flow.connect(cookie, slug, "practices:read practices:write").accessToken();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseABodyOverTheLimitWithAProblemWhenTheLengthIsDeclaredOrNot(boolean declared) {
        send(slug, paddedTo(LIMIT + 1, largestEntry()), declared)
                .expectStatus()
                .isEqualTo(HttpStatus.CONTENT_TOO_LARGE)
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(413)
                .jsonPath("$.detail")
                .isEqualTo(
                        "The request body is larger than " + LIMIT + " bytes." + " The largest learning entry fits.");
    }

    /** The entry has the longest page and four of the largest drawings, with each character escaped. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReachTheToolWithTheLargestEntryInABodyAtTheLimit(boolean declared) {
        send(slug, paddedTo(LIMIT, largestEntry()), declared)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.isError")
                .isEqualTo(true)
                // The check of the sizes comes first, so this problem says that the entry is not too large.
                .jsonPath("$.result._meta['build.hephaestus/problem'].status")
                .isEqualTo(404);
    }

    /**
     * A client token for one workspace passes Spring Security and the workspace filter at another workspace of the same
     * admin. Only the grant guard refuses it, so this answer shows that the guard runs before the size limit.
     */
    @Test
    void shouldCheckTheGrantBeforeTheSize() {
        String other = slug + "-o";
        joinAsAdmin(other);

        send(other, paddedTo(LIMIT + 1, largestEntry()), true)
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldNotLimitAnotherAddressOfTheWorkspace() {
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);
        webTestClient
                .put()
                .uri("/workspaces/{slug}/learning/entries/any-entry/draft", slug)
                .header(HttpHeaders.COOKIE, cookieName + "=" + cookie, "__Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(paddedTo(LIMIT + 1, "{\"expectedRevision\": null}"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    private void joinAsAdmin(String workspaceSlug) {
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(workspaceSlug);
        workspace.setDisplayName("MCP request size");
        workspace.setAccountLogin(workspaceSlug + "-org");
        workspace.setAccountType(AccountType.ORG);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaceRepository, fixtureSql, workspace);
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

    /** A call that saves the largest draft. No entry has the key. */
    private static String largestEntry() {
        String letter = "\\u00e9";
        String picture = "{\"fileName\": \"%d.svg\", \"svg\": \"" + letter.repeat(65_536) + "\"}";
        return """
                {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "save_learning_draft",
                 "arguments": {"key": "any-entry", "expectedRevision": null, "currentVersion": 1, "name": "An entry",
                  "summary": "", "page": "%s", "pictures": [%s], "doneWhen": null, "minutes": null, "source": "PAGE",
                  "webAddress": null, "place": null}}}
                """.formatted(
                        letter.repeat(12_000),
                        IntStream.range(0, 4).mapToObj(picture::formatted).collect(Collectors.joining(",")));
    }

    /** The JSON with spaces after it, so that it has exactly this many bytes. */
    private static byte[] paddedTo(int size, String json) {
        byte[] content = json.getBytes(StandardCharsets.UTF_8);
        byte[] padded = Arrays.copyOf(content, size);
        Arrays.fill(padded, content.length, size, (byte) ' ');
        return padded;
    }
}
