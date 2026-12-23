package de.tum.cit.aet.hephaestus.work.registry;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Each provider that declares incoming events delivers through one mapping, and its adapter checks the delivery. No
 * other address below {@code /webhooks/} is open to a sender without a session. Outline has its adapter only where it
 * is enabled.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class DeclaredWebhookRoutesIntegrationTest extends BaseIntegrationTest {
    /** A click on a button that Hephaestus sent. */
    private static final String SLACK_BUTTONS = "/webhooks/slack/interactivity";

    @Autowired
    private IntegrationManifestRegistry manifests;

    @Autowired
    private List<WebhookSignatureVerifier> verifiers;

    @Autowired
    @Qualifier("ingressSecurityFilterChain")
    private SecurityFilterChain ingress;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void shouldCheckTheDeliveriesOfExactlyTheIntegrationsThatDeclareIncomingEvents() {
        var declared = EnumSet.noneOf(IntegrationKind.class);
        for (var kind : manifests.registeredKinds()) {
            var capabilities = manifests.manifestFor(kind).orElseThrow().capabilities();
            if (capabilities.declared().contains(Capability.WEBHOOK_INGEST)) declared.add(kind);
        }

        assertThat(verifiers)
                .extracting(WebhookSignatureVerifier::kind)
                .containsExactlyInAnyOrderElementsOf(declared)
                .contains(IntegrationKind.OUTLINE);
    }

    @Test
    void shouldReceiveEachDeliveryThroughOneMapping() {
        assertThat(mappings.getHandlerMethods().keySet().stream()
                        .flatMap(mapping -> mapping.getPatternValues().stream())
                        .filter(path -> path.startsWith("/webhooks")))
                .containsExactly("/webhooks/{kind}/{*path}");
    }

    @Test
    void shouldOpenExactlyTheAddressesAtWhichAProviderDelivers() {
        String matcher =
                ((DefaultSecurityFilterChain) ingress).getRequestMatcher().toString();

        assertThat(Pattern.compile("/webhooks[a-z*/{}]*")
                        .matcher(matcher)
                        .results()
                        .map(MatchResult::group))
                .containsExactlyInAnyOrder(
                        "/webhooks/github",
                        "/webhooks/gitlab/connections/**",
                        "/webhooks/slack",
                        SLACK_BUTTONS,
                        "/webhooks/outline/**");
        assertThat(verifiers)
                .allSatisfy(verifier -> assertThat(matcher)
                        .as("SecurityConfig lets a delivery of %s through", verifier.kind())
                        .contains("/webhooks/" + verifier.kind().path()));
        for (String address : List.of(
                "/webhooks/github",
                "/webhooks/gitlab/connections/1/key/route",
                "/webhooks/slack",
                SLACK_BUTTONS,
                "/webhooks/outline/key/route")) {
            assertThat(ingress.matches(new MockHttpServletRequest("POST", address)))
                    .as(address)
                    .isTrue();
        }
        for (String address : List.of(
                "/webhooks",
                "/webhooks/figma",
                "/webhooks/gitlab",
                "/webhooks/gitlab/other",
                "/webhooks/github/other",
                "/webhooks/slack/other",
                "/webhooks/slack/interactivity/other")) {
            assertThat(ingress.matches(new MockHttpServletRequest("POST", address)))
                    .as(address)
                    .isFalse();
        }
    }

    /** The mapping also serves this address. A post without a session already ends at the check for a forged request. */
    @Test
    void shouldAnswerNothingWithoutASignInAtAnAddressThatNoToolDeclares() {
        String address = ApiWebTestClient.root(context, "/webhooks/figma");

        webTestClient
                .get()
                .uri(address)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri(address)
                .bodyValue("{}")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
