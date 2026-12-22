package de.tum.cit.aet.hephaestus.delivery.framework;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.webhook.IntegrationKindRouting;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.framework.IntegrationManifestRegistry;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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

    /** A click on a button that Hephaestus sent. It is no event of the connected tool. */
    private static final String SLACK_BUTTONS = "/webhooks/slack/interactivity";

    @Autowired
    private IntegrationManifestRegistry manifests;

    @Autowired
    private IntegrationKindRouting sharedRoutes;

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
