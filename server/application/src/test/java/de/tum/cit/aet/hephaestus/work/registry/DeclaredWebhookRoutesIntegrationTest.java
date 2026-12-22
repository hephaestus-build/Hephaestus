package de.tum.cit.aet.hephaestus.work.registry;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
import de.tum.cit.aet.hephaestus.connections.webhook.IntegrationKindRouting;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.work.outline.webhook.OutlineRouteCredential;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * An adapter that declares incoming events has an address for them in the running application, and no other adapter
 * has one. Each address is open without a sign-in and checks its delivery itself. No other route below {@code /webhooks/}
 * is open without a sign-in. Outline maps its controller only where it is enabled.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class DeclaredWebhookRoutesIntegrationTest extends BaseIntegrationTest {
    private static final String PREFIX = "/webhooks/";

    /** A click on a button that Hephaestus sent. It is no event of the connected tool. */
    private static final String SLACK_BUTTONS = "/webhooks/slack/interactivity";

    @Autowired
    private IntegrationManifestRegistry manifests;

    @Autowired
    private IntegrationKindRouting sharedRoutes;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    @Qualifier("ingressSecurityFilterChain")
    private SecurityFilterChain ingress;

    @Autowired
    private WebTestClient http;

    @Autowired
    private OutlineRouteCredential outlineRoutes;

    @Autowired
    private ApplicationContext context;

    @Test
    void shouldMapAPathForExactlyTheIntegrationsThatDeclareIncomingEvents() {
        assertThat(receivers(mappings.getHandlerMethods().keySet())).isEqualTo(declared());
    }

    /** Both directions: a declared integration without its address, and an address without a declaration. */
    @Test
    void shouldReportAMissingAndAnUndeclaredPath() {
        var mapped = new HashSet<>(mappings.getHandlerMethods().keySet());
        mapped.removeIf(
                mapping -> mapping.getPatternValues().stream().anyMatch(path -> path.startsWith(PREFIX + "outline/")));
        mapped.add(RequestMappingInfo.paths(PREFIX + "figma")
                .options(mappings.getBuilderConfiguration())
                .build());

        var expected = declared();
        expected.remove(IntegrationKind.OUTLINE);
        expected.add(IntegrationKind.FIGMA);
        assertThat(receivers(mapped)).isEqualTo(expected);
    }

    /** Of all controller routes, the ingress chain leaves only these to their receivers. */
    @Test
    void shouldLeaveOnlyDeclaredWebhooksAndTheCallbackToTheirReceivers() {
        var open = mappings.getHandlerMethods().keySet().stream()
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .filter(pattern -> ingress.matches(request(address(pattern))))
                .toList();

        assertThat(open)
                .containsExactlyInAnyOrder(
                        "/webhooks/{kind}",
                        "/webhooks/slack/interactivity",
                        "/webhooks/gitlab/connections/{connectionId}/{keyId}/{routeId}",
                        "/webhooks/outline/{keyId}/{routeId}",
                        ApiPath.of("/oauth/callback/{kind}"),
                        ApiPath.of("/oauth/callback/{kind}"));
    }

    @Test
    void shouldRefuseAnUnsignedDeliveryAtEachDeclaredPath() {
        assertThat(declaredPaths())
                .containsExactlyInAnyOrder(
                        "/webhooks/github",
                        "/webhooks/gitlab/connections/**",
                        "/webhooks/slack",
                        "/webhooks/slack/interactivity",
                        "/webhooks/outline/**");
        for (String path : declaredPaths()) {
            String address = path.endsWith("/**") ? address(routeBelow(path)) : path;
            assertThat(ingress.matches(request(address))).as(address).isTrue();
            assertThat(post(address, headers -> {})).as(address).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    @Test
    void shouldAskForASignInAtEachPathThatNoIntegrationDeclares() {
        // Without the token, the app chain refuses the request before it asks for the sign-in.
        String csrf = TestAuthUtils.fetchCsrfToken(http);
        for (String address : List.of(
                "/webhooks",
                "/webhooks/figma",
                "/webhooks/gitlab",
                "/webhooks/gitlab/other",
                "/webhooks/github/other",
                "/webhooks/slack/other",
                "/webhooks/slack/interactivity/other")) {
            assertThat(ingress.matches(request(address))).as(address).isFalse();
            assertThat(post(address, TestAuthUtils.withCsrf(csrf))).as(address).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    private List<String> declaredPaths() {
        return manifests.registeredKinds().stream()
                .flatMap(kind -> manifests.manifestFor(kind).orElseThrow().webhookPaths().stream())
                .toList();
    }

    private String routeBelow(String declared) {
        String prefix = declared.substring(0, declared.length() - 2);
        return mappings.getHandlerMethods().keySet().stream()
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .filter(pattern -> pattern.startsWith(prefix))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no receiver below " + declared));
    }

    /** Outline checks the route before the signature, so its address holds a route that Hephaestus issued. */
    private String address(String pattern) {
        return pattern.replace("{kind}", "github")
                .replace(
                        "outline/{keyId}/{routeId}",
                        "outline/" + outlineRoutes.issue().route())
                .replaceAll("\\{[^/]+}", "1")
                .replace("*", "1");
    }

    private static MockHttpServletRequest request(String address) {
        return new MockHttpServletRequest("POST", address);
    }

    private HttpStatusCode post(String address, Consumer<HttpHeaders> headers) {
        return http.post()
                .uri(ApiWebTestClient.root(context, address))
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers)
                .bodyValue("{}")
                .exchange()
                .returnResult(Void.class)
                .getStatus();
    }

    private EnumSet<IntegrationKind> declared() {
        var declared = EnumSet.noneOf(IntegrationKind.class);
        for (var kind : manifests.registeredKinds()) {
            if (manifests
                    .manifestFor(kind)
                    .orElseThrow()
                    .capabilities()
                    .declared()
                    .contains(Capability.WEBHOOK_INGEST)) declared.add(kind);
        }
        return declared;
    }

    /**
     * The integrations with a path under {@code /webhooks/} that answers a POST, which a mapping without a method also
     * does. The shared path serves the kinds that it routes. Any other path names its integration first.
     */
    private EnumSet<IntegrationKind> receivers(Set<RequestMappingInfo> mapped) {
        var receivers = EnumSet.noneOf(IntegrationKind.class);
        for (var mapping : mapped) {
            var methods = mapping.getMethodsCondition().getMethods();
            if (!methods.isEmpty() && !methods.contains(RequestMethod.POST)) continue;
            for (var path : mapping.getPatternValues()) {
                if (!path.startsWith(PREFIX) || path.equals(SLACK_BUTTONS)) continue;
                if (path.equals(PREFIX + "{kind}")) {
                    Arrays.stream(IntegrationKind.values())
                            .filter(sharedRoutes::routes)
                            .forEach(receivers::add);
                } else {
                    String name = path.substring(PREFIX.length()).split("/", 2)[0];
                    receivers.add(IntegrationKind.valueOf(name.toUpperCase(Locale.ROOT)));
                }
            }
        }
        return receivers;
    }
}
