package de.tum.cit.aet.hephaestus.mentoring.integrations.slack;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.operator.OperatorStatementDTO;
import de.tum.cit.aet.hephaestus.accounts.operator.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationAudience;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackConversationInputGuard;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SlackSeamDefaultsConfigurationTest extends BaseUnitTest {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(SlackSeamDefaultsConfiguration.class);

    @Test
    void shouldDenyPersonalContextWhenSlackIsDisabled() {
        runner.withPropertyValues("hephaestus.integration.slack.enabled=false").run(context -> {
            assertThat(context)
                    .hasSingleBean(ConversationTurnContextStore.PersonalContextGrant.class)
                    .doesNotHaveBean(SlackConversationInputGuard.class);
            var grant = context.getBean(ConversationTurnContextStore.PersonalContextGrant.class);
            var audience = new ConversationAudience("T1", "D1", "U1");
            assertThat(grant.allowsPersonalContext(1L, 2L, "slack:T1:D1:1.0", audience))
                    .isFalse();
        });
    }

    @Test
    void shouldUseThePersonalContextGrantAdapterWhenPresent() {
        ConversationTurnContextStore.PersonalContextGrant adapter =
                (workspaceId, accountId, requestId, audience) -> true;
        runner.withPropertyValues("hephaestus.integration.slack.enabled=true")
                .withBean(ConversationTurnContextStore.PersonalContextGrant.class, () -> adapter)
                .withBean(
                        OperatorStatementQuery.class, () -> () -> new OperatorStatementDTO(null, null, "Instance help"))
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(ConversationTurnContextStore.PersonalContextGrant.class)
                            .hasSingleBean(SlackConversationInputGuard.class);
                    assertThat(context.getBean(SlackConversationInputGuard.class)
                                    .supportReply("I want to die"))
                            .hasValueSatisfying(reply -> assertThat(reply).endsWith("Instance help"));
                    assertThat(context.getBean(ConversationTurnContextStore.PersonalContextGrant.class))
                            .isSameAs(adapter);
                });
    }
}
