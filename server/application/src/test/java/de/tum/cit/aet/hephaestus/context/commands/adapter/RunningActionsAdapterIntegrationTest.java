package de.tum.cit.aet.hephaestus.context.commands.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

class RunningActionsAdapterIntegrationTest extends BaseIntegrationTest {
    @Test
    void shouldReturnOnlyActionsWithoutAnEnd(
            @Autowired RunningActions actionsOfAPerson,
            @Autowired AgentActions actions,
            @Autowired TransactionTemplate transactions,
            @Autowired @FixtureSql.Rows JdbcTemplate jdbc) {
        // The erasure asks inside its own transaction.
        Predicate<List<String>> running =
                keys -> Objects.requireNonNull(transactions.execute(status -> actionsOfAPerson.anyRunningByKey(keys)));
        String key = "key:" + UUID.randomUUID();
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                "lane:" + UUID.randomUUID(),
                key,
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(null, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));

        assertThat(running.test(List.of())).isFalse();
        assertThat(running.test(List.of(key + "-unknown"))).isFalse();
        assertThat(running.test(List.of(key))).isTrue();

        jdbc.update("""
                UPDATE agent_action SET state='CANCELLED',stop_reason='WITHDRAWN',payload=NULL,ended_at=now()
                WHERE id=?
                """, id);
        assertThat(running.test(List.of(key))).isFalse();
    }
}
