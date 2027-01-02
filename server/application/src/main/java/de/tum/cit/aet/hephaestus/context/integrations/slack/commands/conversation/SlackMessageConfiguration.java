package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class SlackMessageConfiguration {

    @Bean
    SlackMessageAdapter slackRemove(SlackMessageContent owner) {
        return owner.adapter(SlackMessageAdapter.REMOVE);
    }

    @Bean
    SlackMessageAdapter slackNotice(SlackMessageContent owner) {
        return owner.adapter(SlackMessageAdapter.NOTICE);
    }

    @Bean
    SlackMessageAdapter slackConsent(SlackMessageContent owner) {
        return owner.adapter(SlackMessageAdapter.CONSENT);
    }
}
