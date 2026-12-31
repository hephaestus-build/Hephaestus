package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class SlackMessageConfiguration {

    @Bean
    SlackMessageAdapter slackPost(SlackMessageContent owner) {
        return owner.adapter(SlackMessageAdapter.POST);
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
