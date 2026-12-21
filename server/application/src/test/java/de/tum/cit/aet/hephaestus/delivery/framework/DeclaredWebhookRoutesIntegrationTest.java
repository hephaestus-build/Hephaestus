package de.tum.cit.aet.hephaestus.delivery.framework;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.spi.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.framework.IntegrationManifestRegistry;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * An adapter that declares incoming events has an address for them in the running application, and no other adapter
 * has one. Outline maps its controller only where it is enabled.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class DeclaredWebhookRoutesIntegrationTest extends BaseIntegrationTest {
    private static final String PREFIX = "/webhooks/";
    private static final String SHARED = "/webhooks/{kind}";

    /** A click on a button that Hephaestus sent. It is no event of the connected tool. */
    private static final String SLACK_BUTTONS = "/webhooks/slack/interactivity";

    @Autowired
    private IntegrationManifestRegistry manifests;

    @Autowired
    private List<WebhookSignatureVerifier> sharedPath;

    @Autowired
    @Qualifier("ingressSecurityFilterChain")
    private SecurityFilterChain ingress;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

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

    /** A provider has no session, so a path outside the ingress chain is refused before its controller runs. */
    @Test
    void shouldLetADeliveryOnEveryMappedPathReachItsController() {
        var paths = new HashSet<String>();
        for (var mapping : mappings.getHandlerMethods().keySet()) {
            for (var path : mapping.getPatternValues()) {
                if (path.equals(SHARED)) {
                    sharedPath.forEach(verifier ->
                            paths.add(PREFIX + verifier.kind().name().toLowerCase(Locale.ROOT)));
                } else if (path.startsWith(PREFIX)) {
                    paths.add(path.replaceAll("\\{[^}]+}", "1"));
                }
            }
        }

        assertThat(paths)
                .contains(PREFIX + "github", SLACK_BUTTONS)
                .allSatisfy(path -> assertThat(ingress.matches(new MockHttpServletRequest("POST", path)))
                        .as("SecurityConfig lets a delivery to %s through", path)
                        .isTrue());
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
     * does. The shared path serves the kinds that verify its deliveries. Any other path names its integration first.
     */
    private EnumSet<IntegrationKind> receivers(Set<RequestMappingInfo> mapped) {
        var receivers = EnumSet.noneOf(IntegrationKind.class);
        for (var mapping : mapped) {
            var methods = mapping.getMethodsCondition().getMethods();
            if (!methods.isEmpty() && !methods.contains(RequestMethod.POST)) continue;
            for (var path : mapping.getPatternValues()) {
                if (!path.startsWith(PREFIX) || path.equals(SLACK_BUTTONS)) continue;
                if (path.equals(SHARED)) {
                    sharedPath.forEach(verifier -> receivers.add(verifier.kind()));
                } else {
                    String name = path.substring(PREFIX.length()).split("/", 2)[0];
                    receivers.add(IntegrationKind.valueOf(name.toUpperCase(Locale.ROOT)));
                }
            }
        }
        return receivers;
    }
}
