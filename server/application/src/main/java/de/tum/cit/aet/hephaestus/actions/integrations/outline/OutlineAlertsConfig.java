package de.tum.cit.aet.hephaestus.actions.integrations.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.notification.WorkspaceAlertEmailListener.Tool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OutlineAlertsConfig {
    @Bean
    public static Tool outlineAlertText() {
        var kind = IntegrationKind.OUTLINE;
        return new Tool(
                kind,
                "",
                "/outline",
                "API key",
                "Check that the owner of the API key can manage webhooks in Outline. If they can, ask your instance operator to check the server log.",
                "Outline refuses the API key that Hephaestus uses, for example because the key was deleted or has expired, or because Outline suspended its owner.",
                "",
                "",
                "");
    }
}
