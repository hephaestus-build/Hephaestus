package de.tum.cit.aet.hephaestus.integration.slack;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackConversationInputGuard;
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
                    .hasSingleBean(ConversationTurnContextStore.SlackGrant.class)
                    .doesNotHaveBean(SlackConversationInputGuard.class);
            var grant = context.getBean(ConversationTurnContextStore.SlackGrant.class);
            assertThat(grant.allowsPersonalContext(1L, 2L, "slack:T1:D1:1.0")).isFalse();
        });
    }

    @Test
    void shouldUseTheSlackGrantAdapterWhenPresent() {
        ConversationTurnContextStore.SlackGrant adapter = (workspaceId, accountId, requestId) -> true;
        runner.withPropertyValues("hephaestus.integration.slack.enabled=true")
                .withBean(ConversationTurnContextStore.SlackGrant.class, () -> adapter)
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(ConversationTurnContextStore.SlackGrant.class)
                            .hasSingleBean(SlackConversationInputGuard.class);
                    assertThat(context.getBean(ConversationTurnContextStore.SlackGrant.class))
                            .isSameAs(adapter);
                });
    }
}
