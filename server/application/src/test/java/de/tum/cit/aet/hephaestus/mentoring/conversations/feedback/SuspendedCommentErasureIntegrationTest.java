package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.WithOutline;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@WithOutline
class SuspendedCommentErasureIntegrationTest extends AbstractToolCommentIntegrationTest {
    @Autowired
    private PersonDataService service;

    @ParameterizedTest
    @ValueSource(
            strings = {ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST, ItemKind.DOCUMENT, "figma.file"})
    void shouldWaitInASuspendedWorkspaceThenShowTheCommentToTheAdministrator(String kind) {
        commentOn(new ItemKind(kind));
        long colleague = accountId(persistUser("resting-suspended"));
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE send_intent SET writer_account_ids=ARRAY[?]::bigint[] WHERE item_id=? AND intent_key='w1'",
                        colleague,
                        item);
        jdbc.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", ws);
        long admin =
                Objects.requireNonNull(persistOrganizationAdmin("Erasure admin").getId());
        var request = service.preview(admin, colleague, List.of()).request().getId();
        service.requestErasure(request, admin, false, false);
        service.run(request);

        var id = Objects.requireNonNull(jdbc.queryForObject("""
            SELECT id FROM agent_action WHERE workspace_id=? AND kind='INTEGRATION' AND wanted='GONE'
            """, UUID.class, ws));
        assertThat(executor.runNow(id).orElseThrow()).isInstanceOf(ActionResult.Defer.class);
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        jdbc.update("""
            UPDATE agent_action SET expires_at=now()-interval '1 second',next_attempt_at=now()-interval '1 second'
            WHERE id=?
            """, id);
        ActionTestSupport.endStale(context, id);
        service.run(request);
        var stopped = service.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(stopped.externalDeliveries()).contains(new ExternalDelivery(ws, kind + " " + COMMENT));
    }
}
