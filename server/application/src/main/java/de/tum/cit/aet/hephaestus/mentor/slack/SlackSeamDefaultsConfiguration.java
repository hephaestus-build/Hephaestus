package de.tum.cit.aet.hephaestus.mentor.slack;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.slack.events.KeywordSlackConversationInputGuard;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationInputGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSupportResources;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Defaults for Slack conversation inputs and personal context.
 *
 * <p>Each default lives on a {@code @Bean} factory method rather than a component-scanned {@code @Component}:
 * {@code @ConditionalOnMissingBean} is only evaluated deterministically for {@code @Bean} methods, so on a
 * scanned component it left the default unregistered and broke context startup.
 */
@Configuration
class SlackSeamDefaultsConfiguration {

    @Bean
    @ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
    @ConditionalOnMissingBean(SlackConversationInputGuard.class)
    SlackConversationInputGuard slackConversationInputGuard(WorkspaceSupportResources supportResources) {
        return new KeywordSlackConversationInputGuard(supportResources);
    }

    @Bean
    @ConditionalOnMissingBean(ConversationTurnContextStore.PersonalContextGrant.class)
    ConversationTurnContextStore.PersonalContextGrant noPersonalContextGrant() {
        return (workspaceId, accountId, requestId, audience) -> false;
    }
}
