package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.operator.OperatorStatementDTO;
import de.tum.cit.aet.hephaestus.accounts.account.operator.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackConversationInputGuard;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SlackSeamDefaultsConfigurationTest extends BaseUnitTest {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(SlackSeamDefaultsConfiguration.class);

    @Test
    void shouldGuardNoInputWhenSlackIsDisabled() {
        runner.withPropertyValues("hephaestus.integration.slack.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SlackConversationInputGuard.class));
    }

    @Test
    void shouldGiveTheHelpOfTheInstanceWhenSlackIsEnabled() {
        runner.withPropertyValues("hephaestus.integration.slack.enabled=true")
                .withBean(
                        OperatorStatementQuery.class, () -> () -> new OperatorStatementDTO(null, null, "Instance help"))
                .run(context -> assertThat(context.getBean(SlackConversationInputGuard.class)
                                .supportReply("I want to die"))
                        .hasValueSatisfying(reply -> assertThat(reply).endsWith("Instance help")));
    }
}
