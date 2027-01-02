package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;

/**
 * Freezes the Slack replies that a person's erasure deletes (#5447 C1): one row key per reply, by its workspace and
 * locator. They are the Hephaestus answers in the person's own DMs (#5842). The erasure takes them when it is admitted,
 * and adds each reply that Slack confirmed since. The erasure step of this store waits until Slack answered every
 * delete, and an administrator resolves a reply that Hephaestus could not delete. It holds no table: the rows stay in
 * their own store, and the request keeps each delete's outcome. With Slack off on this server, it freezes no reply to
 * delete, and the replies stay the administrator's. It still freezes the line of the answers that Slack did not
 * confirm: an answer whose send never ended is in no other store.
 */
final class SlackReplyDeletionPersonDataStore implements PersonDataCatalog.Store {
    private final SlackDeliveries deliveries;
    private final ObjectProvider<SlackReplyDeletion> deletion;

    SlackReplyDeletionPersonDataStore(SlackDeliveries deliveries, ObjectProvider<SlackReplyDeletion> deletion) {
        this.deliveries = deliveries;
        this.deletion = deletion;
    }

    @Override
    public String store() {
        return SlackReplyDeletion.STORE;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        boolean deletes = deletion.getIfAvailable() != null;
        var account = person.accountId();
        var direct = account == null
                ? List.<ExternalDelivery>of()
                : deliveries.forAccount(account).replies();
        return new PersonDataSelection(SlackReplyDeletion.grouped(direct).stream()
                .filter(answer -> (deletes && SlackReplyDeletion.namesMessage(answer.locator()))
                        || SlackReplyDeletion.listsUnconfirmed(answer.locator()))
                .map(reply -> new PersonDataSelection.RowKey(
                        Map.of("workspace_id", Long.toString(reply.workspaceId()), "locator", reply.locator())))
                .toList());
    }

    /** It holds no row of its own. The store of the person's Slack messages counts an answer that is left. */
    @Override
    public PersonDataSelection left(PersonScope person) {
        return new PersonDataSelection(List.of());
    }

    /** Live: an answer that Slack confirms after the preview does not refuse the confirmation. */
    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    /** The store of the person's Slack messages controls what the export can show. */
    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        return List.of();
    }

    /**
     * Slack deleted the replies before this step, or an administrator resolved them, and the request's completion drops
     * their record.
     */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return selection.rows().size();
    }
}
