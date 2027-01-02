package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import de.tum.cit.aet.hephaestus.accounts.account.operator.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.KeywordSlackConversationInputGuard;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackConversationInputGuard;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The default guard of Slack conversation inputs.
 *
 * <p>It lives on a {@code @Bean} factory method rather than a component-scanned {@code @Component}:
 * {@code @ConditionalOnMissingBean} is only evaluated deterministically for {@code @Bean} methods, so on a
 * scanned component it left the default unregistered and broke context startup.
 */
@Configuration
class SlackSeamDefaultsConfiguration {

    @Bean
    @ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
    @ConditionalOnMissingBean(SlackConversationInputGuard.class)
    SlackConversationInputGuard slackConversationInputGuard(OperatorStatementQuery operator) {
        return new KeywordSlackConversationInputGuard(operator);
    }
}
