package de.tum.cit.aet.hephaestus.actions.integrations.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.notification.WorkspaceAlertEmailListener.Tool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SlackAlertsConfig {
    @Bean
    public static Tool slackAlertText() {
        var kind = IntegrationKind.SLACK;
        return new Tool(
                kind,
                "",
                "/slack",
                "token",
                "",
                "Slack did not confirm the token that Hephaestus uses. Until Slack accepts a token again, Hephaestus does not use the Slack data of this workspace. This alone erases nothing. Messages are still deleted when their retention period ends. If someone removed the app in Slack, select Disconnect Slack, which erases the data now. If the app is still installed, allow the IP address of the Hephaestus server in the settings of the Slack app, or replace the token.",
                "Slack ended the access of the Hephaestus app, for example because someone removed the app. Hephaestus no longer uses the messages, channels and conversations that it stored from Slack for this workspace. It deletes them, and the practice results and feedback that came from them, on the date that Integrations → Slack shows. To keep them, connect the same Slack workspace before that date. Hephaestus cannot use Slack until you connect it again.",
                "Slack ended the access of the Hephaestus app, for example because someone removed the app. Hephaestus deletes the messages, channels and conversations that it stored from Slack for this workspace, and the practice results and feedback that came from them. To use Slack again, connect it, add each channel that you want, then select Activate monitoring in its menu.",
                " If Hephaestus had already deleted the Slack data, add each channel that you want again, then select Activate monitoring in its menu.");
    }
}
