package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicUsageLink;
import jakarta.servlet.Filter;
import java.net.URI;
import java.util.HashSet;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The server serves the built web app (ADR 0100): the page with its config record for every client route, the files
 * with their cache rules, the legal pages, the two discovery documents, and the rules of public workspace hosts.
 * The base class turns those hosts on under {@code hephaestus.build}, and the test profile serves the fixture in
 * {@code src/test/resources/web-app-fixture}, also when a built web app is on the classpath.
 */
class WebAppIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebApplicationContext application;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PublicUsageLink publicUsage;

    /** Runs the background read of the switch, as the scheduler does on a server; tests run no scheduler. */
    private void readTheSwitchInTheBackground() {
        Object policy = AopTestUtils.getTargetObject(publicUsage);
        ReflectionTestUtils.invokeMethod(policy, "refreshLastKnownAllowed");
    }

    /** MockMvc runs only the filters it is given: the host rules, then Spring Security. */
    @Autowired
    private FilterRegistrationBean<OncePerRequestFilter> workspaceHostGuardFilter;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(application)
                .addFilter(Objects.requireNonNull(workspaceHostGuardFilter.getFilter()))
                .addFilter(application.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private static MockHttpServletRequestBuilder onHost(MockHttpServletRequestBuilder request, String host) {
        return request.with(servletRequest -> {
            servletRequest.setServerName(host);
            return servletRequest;
        });
    }

    @Test
    void shouldServeThePageWithItsConfigRecordWhenAClientRouteIsRead() throws Exception {
        for (String path : new String[] {"/", "/index.html", "/w/acme/practices", "/w/acme/profile/jane.doe"}) {
            mvc().perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", startsWith("text/html")))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Content-Security-Policy", containsString("'strict-dynamic'")))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Permissions-Policy", containsString("camera=()")))
                    .andExpect(header().doesNotExist("Set-Cookie"))
                    .andExpect(content()
                            .string(allOf(
                                    containsString("<script type=\"application/json\" id=\"hephaestus-config\">"),
                                    containsString("\"serverUrl\":\"https://hephaestus.build/api\""),
                                    containsString("\"version\":\"0.0.0-development\""),
                                    containsString("\"xsrfCookieName\":\"__Host-XSRF-TOKEN\""))));
        }
        mvc().perform(head("/w/acme"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("'strict-dynamic'")));
    }

    @Test
    void shouldKeepEveryPageButTheStartPageAndAWorkspacesOwnPageOutOfSearchResults() throws Exception {
        // The page of a workspace sets its own robots meta tag. A header here would overrule the workspace's choice.
        for (String path : new String[] {"/", "/w/acme", "/w/acme/"}) {
            mvc().perform(get(path)).andExpect(status().isOk()).andExpect(header().doesNotExist("X-Robots-Tag"));
        }
        for (String path : new String[] {
            "/index.html", "/login", "/usage", "/about", "/imprint", "/w", "/w/acme/login", "/w/acme/activity", "/admin"
        }) {
            mvc().perform(get(path)).andExpect(status().isOk()).andExpect(header().string("X-Robots-Tag", "noindex"));
        }
        mvc().perform(head("/login")).andExpect(header().string("X-Robots-Tag", "noindex"));
    }

    private void switchPublicUsage(boolean on) {
        jdbc.update(
                "INSERT INTO instance_settings (id, silent_mode_engaged, version, public_usage_allowed)"
                        + " VALUES (1, true, 0, ?) ON CONFLICT (id) DO UPDATE SET public_usage_allowed = ?",
                on,
                on);
    }

    private void expectPublicUsage(boolean on) throws Exception {
        for (var request : new MockHttpServletRequestBuilder[] {get("/"), get("/w/acme/practices")}) {
            mvc().perform(request)
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("\"publicUsage\":" + on + "}")));
        }
    }

    @Test
    @ResourceLock("the public usage page of the instance")
    void shouldTellThePageWhetherHephaestusInNumbersIsOnFromTheBackgroundRead() throws Exception {
        switchPublicUsage(true);
        readTheSwitchInTheBackground();
        expectPublicUsage(true);

        // A page load never reads the database: the switch shows only after the next background read.
        switchPublicUsage(false);
        expectPublicUsage(true);
        readTheSwitchInTheBackground();
        expectPublicUsage(false);
    }

    @Test
    void shouldGiveEveryPageItsOwnScriptNonceAndAllowOnlyTheScriptsThatCarryIt() throws Exception {
        var nonces = new HashSet<String>();
        for (int read = 0; read < 2; read++) {
            MvcResult result = mvc().perform(get("/w/acme/practices"))
                    .andExpect(status().isOk())
                    .andExpect(header().string(
                                    "Content-Security-Policy-Report-Only", "require-trusted-types-for 'script'"))
                    .andReturn();
            String policy = result.getResponse().getHeader("Content-Security-Policy");
            Matcher scripts = Pattern.compile("script-src 'nonce-([A-Za-z0-9+/=]{24})' 'strict-dynamic';")
                    .matcher(Objects.requireNonNull(policy));
            assertThat(scripts.find()).as(policy).isTrue();
            String nonce = scripts.group(1);
            String page = result.getResponse().getContentAsString();
            // The module script and the meta tag that Vite's preloads read both carry this response's nonce.
            assertThat(page)
                    .contains("src=\"/assets/index-abc123.js\" nonce=\"" + nonce + "\"")
                    .contains("<meta property=\"csp-nonce\" nonce=\"" + nonce + "\"")
                    .doesNotContain(WebAppIndex.NONCE_PLACEHOLDER);
            assertThat(policy).doesNotContain("script-src 'self'");
            nonces.add(nonce);
        }
        assertThat(nonces).as("a nonce per response").hasSize(2);
    }

    @Test
    void shouldKeepTheSelfScriptPolicyAndNoTrustedTypesReportOnAFileThatIsNotThePage() throws Exception {
        mvc().perform(get("/manifest.json"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self';")))
                .andExpect(header().doesNotExist("Content-Security-Policy-Report-Only"));
    }

    @Test
    void shouldAnswerAnAnonymousProbeWithItsStatusOnly() {
        // Every path reaches the server, so a caller without authority sees no component and no detail.
        for (String path : new String[] {"/livez", "/readyz"}) {
            webTestClient
                    .get()
                    .uri(ApiWebTestClient.root(application, path))
                    .header(HttpHeaders.HOST, "hephaestus.build")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .json("{\"status\":\"UP\"}", JsonCompareMode.STRICT);
        }
    }

    @Test
    void shouldServeAPrecompressedAssetForAYearWhenTheBrowserAcceptsBrotli() throws Exception {
        mvc().perform(get("/assets/index-abc123.js").header("Accept-Encoding", "br, gzip"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Encoding", "br"))
                .andExpect(header().string("Vary", containsString("Accept-Encoding")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "max-age=31536000, public, immutable"))
                .andExpect(content().string("brotli bytes of the asset\n"));
        mvc().perform(get("/assets/index-abc123.js"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Content-Encoding"))
                .andExpect(content().string("console.log(\"app\");\n"));
    }

    @Test
    void shouldRevalidateAFileThatIsNotAnAsset() throws Exception {
        mvc().perform(get("/manifest.json"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache"));
    }

    @Test
    void shouldAnswerNotFoundWhenAPathUnderAServerRootNamesNothing() throws Exception {
        for (String path : new String[] {"/assets/missing.js", "/legal/_disclaimer/missing.md"}) {
            mvc().perform(get(path))
                    .andExpect(status().isNotFound())
                    .andExpect(header().string("Content-Type", not(startsWith("text/html"))));
        }
        // The server's own roots are not the web app: an unknown path there is not public and is never the page.
        mvc().perform(get("/.well-known/missing")).andExpect(status().isUnauthorized());
    }

    @Test
    void shouldKeepTheApiAuthenticatedWhenItsPathIsEncoded() throws Exception {
        // Spring MVC decodes `/%61pi/user` to the API's `/api/user`; the web app's permit must not reach it.
        mvc().perform(get(URI.create("/%61pi/user"))).andExpect(status().isUnauthorized());
        mvc().perform(onHost(get(URI.create("/%61pi/identity-providers")), "acme.hephaestus.build"))
                .andExpect(status().isPermanentRedirect())
                .andExpect(header().string("Location", "https://hephaestus.build/w/acme/%61pi/identity-providers"));
    }

    @Test
    void shouldAnswerNotFoundWhenAMissingImageIsRead() throws Exception {
        mvc().perform(get("/missing.png")).andExpect(status().isNotFound());
        // A dotted path that is no image stays a client route: a login can contain a dot.
        mvc().perform(get("/w/acme/profile/jane.md")).andExpect(status().isOk());
    }

    @Test
    void shouldServeALegalPageAsMarkdownForThisDeploymentOnly() throws Exception {
        mvc().perform(get("/legal/_disclaimer/imprint.md"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("text/markdown")))
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"))
                .andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"))
                .andExpect(header().string("Cache-Control", "max-age=300, must-revalidate"));
        // No override directory is configured, so the web app falls back to the placeholder.
        mvc().perform(get("/legal-overrides/imprint.md")).andExpect(status().isNotFound());
    }

    @Test
    void shouldPublishTheInstanceMetadataWithoutStoringIt() throws Exception {
        mvc().perform(get("/.well-known/hephaestus.json"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.apexOrigin").value("https://hephaestus.build"))
                // A build from source is no release, so the document names none.
                .andExpect(jsonPath("$.version").value(""));
    }

    @Test
    void shouldPublishTheSecurityContactWithItsCanonicalAddress() throws Exception {
        mvc().perform(get("/.well-known/security.txt"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("text/plain")))
                .andExpect(content()
                        .string(allOf(
                                startsWith("Contact: mailto:security@hephaestus.build\n"),
                                containsString("\nCanonical: https://hephaestus.build/.well-known/security.txt\n"),
                                containsString("\nExpires: "))));
    }

    @Test
    void shouldMoveEveryPathOfAWorkspaceHostToTheInstanceHost() throws Exception {
        for (String[] move : new String[][] {
            {"/", "https://hephaestus.build/w/acme"},
            {"/practice-profile?tab=all", "https://hephaestus.build/w/acme/practice-profile?tab=all"},
            {"/api/identity-providers", "https://hephaestus.build/w/acme/api/identity-providers"},
            {"/login", "https://hephaestus.build/w/acme/login"},
            {"/.well-known/hephaestus.json", "https://hephaestus.build/w/acme/.well-known/hephaestus.json"},
            {"//evil.example", "https://hephaestus.build/w/acme//evil.example"}
        }) {
            mvc().perform(onHost(get(URI.create("https://acme.hephaestus.build" + move[0])), "acme.hephaestus.build"))
                    .andExpect(status().isPermanentRedirect())
                    .andExpect(header().string("Location", move[1]))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().doesNotExist("Set-Cookie"));
        }
    }

    @Test
    void shouldGrantAWorkspaceHostNoCrossOriginAccess() throws Exception {
        mvc().perform(options("/user")
                        .header(HttpHeaders.ORIGIN, "https://acme.hephaestus.build")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void shouldServeAWorkspacePathOnTheInstanceHost() throws Exception {
        mvc().perform(onHost(get("/w/acme/practices"), "hephaestus.build")).andExpect(status().isOk());
    }

    @Test
    void shouldAnswerNotFoundWhenTheHostNamesNoPossibleWorkspace() throws Exception {
        for (String host : new String[] {"www.hephaestus.build", "a--b.hephaestus.build", "x.y.hephaestus.build"}) {
            mvc().perform(onHost(get("/"), host)).andExpect(status().isNotFound());
        }
    }

    @Test
    void shouldMoveAWorkspaceHostWrittenWithItsRootDot() throws Exception {
        mvc().perform(onHost(get("/practices"), "acme.hephaestus.build."))
                .andExpect(status().isPermanentRedirect())
                .andExpect(header().string("Location", "https://hephaestus.build/w/acme/practices"));
    }

    @Test
    void shouldSendTheHeaderSetWhenTheHostRulesAnswerThemselves() {
        // A real server, so the 404 also passes the container's error dispatch.
        assertHeaderSet(rootRequest(HttpMethod.GET, "www.hephaestus.build", "/")
                        .exchange()
                        .expectStatus()
                        .isNotFound())
                .expectHeader()
                .doesNotExist("Set-Cookie")
                .expectBody(Void.class);
        assertHeaderSet(rootRequest(HttpMethod.GET, "acme.hephaestus.build", "/api/identity-providers")
                        .exchange()
                        .expectStatus()
                        .isPermanentRedirect())
                .expectBody(Void.class);
    }

    @Test
    void shouldMoveAReadOnHeadAndNeverMoveAWrite() {
        rootRequest(HttpMethod.HEAD, "acme.hephaestus.build", "/practices")
                .exchange()
                .expectStatus()
                .isPermanentRedirect()
                .expectHeader()
                .valueEquals("Location", "https://hephaestus.build/w/acme/practices")
                .expectBody(Void.class);
        // A 308 keeps the method and body, so a moved POST would replay a write on another origin.
        for (HttpMethod method :
                new HttpMethod[] {HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.OPTIONS}) {
            rootRequest(method, "acme.hephaestus.build", "/api/user")
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectHeader()
                    .doesNotExist("Location")
                    .expectHeader()
                    .doesNotExist("Set-Cookie")
                    .expectBody(Void.class);
        }
    }

    /** HSTS goes only on a secure request, as on every other response. */
    @Test
    void shouldSendHstsOnASecureRequestToAWorkspaceHost() throws Exception {
        mvc().perform(onHost(get("/practices").secure(true), "acme.hephaestus.build"))
                .andExpect(status().isPermanentRedirect())
                .andExpect(header().string("Strict-Transport-Security", containsString("max-age=2592000")));
    }

    private WebTestClient.RequestHeadersSpec<?> rootRequest(HttpMethod method, String host, String path) {
        return webTestClient
                .method(method)
                .uri(ApiWebTestClient.root(application, path))
                .header(HttpHeaders.HOST, host);
    }

    private static WebTestClient.ResponseSpec assertHeaderSet(WebTestClient.ResponseSpec response) {
        return response.expectHeader()
                .value("Content-Security-Policy", value -> assertThat(value).contains("script-src 'self';"))
                .expectHeader()
                .valueEquals("X-Frame-Options", "DENY")
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader()
                .valueEquals("Cross-Origin-Opener-Policy", "same-origin")
                .expectHeader()
                .value("Permissions-Policy", value -> assertThat(value).contains("camera=()"));
    }
}
