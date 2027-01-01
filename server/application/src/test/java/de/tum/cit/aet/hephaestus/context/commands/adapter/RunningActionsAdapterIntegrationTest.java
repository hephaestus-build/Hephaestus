package de.tum.cit.aet.hephaestus.context.commands.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

class RunningActionsAdapterIntegrationTest extends BaseIntegrationTest {
    @Test
    void shouldReturnOnlyActionsWithoutAnEnd(
            @Autowired RunningActions running, @Autowired AgentActions actions, @Autowired JdbcTemplate jdbc) {
        String key = "key:" + UUID.randomUUID();
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                "lane:" + UUID.randomUUID(),
                key,
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(null, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));

        assertThat(running.anyRunningByKey(List.of())).isFalse();
        assertThat(running.anyRunningByKey(List.of(key + "-unknown"))).isFalse();
        assertThat(running.anyRunningByKey(List.of(key))).isTrue();

        jdbc.update("""
                UPDATE agent_action SET state='CANCELLED',stop_reason='WITHDRAWN',payload=NULL,ended_at=now()
                WHERE id=?
                """, id);
        assertThat(running.anyRunningByKey(List.of(key))).isFalse();
    }
}
