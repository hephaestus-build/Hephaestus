package de.tum.cit.aet.hephaestus.delivery.framework;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.webhook.IntegrationKindRouting;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.framework.IntegrationManifestRegistry;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * An adapter that declares incoming events has an address for them in the running application, and no other adapter
 * has one. Outline maps its controller only where it is enabled.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class DeclaredWebhookRoutesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private IntegrationManifestRegistry manifests;

    @Autowired
    private IntegrationKindRouting sharedRoutes;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Test
    void shouldMapAPathForExactlyTheIntegrationsThatDeclareIncomingEvents() {
        var declared = declared();

        assertThat(declaredWithoutPath(declared)).isEmpty();
        assertThat(declaredWithoutPath(EnumSet.complementOf(declared)))
                .as("integrations that declare no incoming events")
                .isEqualTo(EnumSet.complementOf(declared));
    }

    /** The check must see a missing controller, so it is also given a declaration that nothing maps. */
    @Test
    void shouldReportADeclarationWithoutAMappedPath() {
        var declared = declared();
        declared.add(IntegrationKind.FIGMA);

        assertThat(declaredWithoutPath(declared)).containsExactly(IntegrationKind.FIGMA);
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

    private Set<IntegrationKind> declaredWithoutPath(Set<IntegrationKind> declared) {
        var missing = EnumSet.noneOf(IntegrationKind.class);
        for (var kind : declared) {
            if (!isMapped(kind)) missing.add(kind);
        }
        return missing;
    }

    /** The shared path serves the kinds that it routes. Any other kind needs a path that names one of its connections. */
    private boolean isMapped(IntegrationKind kind) {
        String name = kind.name().toLowerCase(Locale.ROOT);
        boolean shared = sharedRoutes.resolve(name).isPresent();
        return mappings.getHandlerMethods().keySet().stream()
                .filter(mapping -> mapping.getMethodsCondition().getMethods().contains(RequestMethod.POST))
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .anyMatch(path -> shared
                        ? path.equals("/webhooks/{kind}")
                        : path.startsWith("/webhooks/" + name + "/") && path.contains("{"));
    }
}
