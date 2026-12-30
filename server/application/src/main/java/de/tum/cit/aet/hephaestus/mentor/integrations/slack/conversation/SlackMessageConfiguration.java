package de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.actions.action.ActionKind;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
class SlackMessageConfiguration {

    @Bean
    SlackMessageAdapter slackPost(SlackMessageContent owner) {
        return owner.adapter(ActionKind.SLACK_POST);
    }

    @Bean
    SlackMessageAdapter slackNotice(SlackMessageContent owner) {
        return owner.adapter(ActionKind.SLACK_NOTICE);
    }

    @Bean
    SlackMessageAdapter slackConsent(SlackMessageContent owner) {
        return owner.adapter(ActionKind.SLACK_CONSENT);
    }
}
