package de.tum.cit.aet.hephaestus.mentor.practices.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;

/**
 * Freezes the Slack replies that a person's erasure deletes (#5447 C1): one row key per reply, by its workspace and
 * locator, taken from the person's feedback copies when the erasure is admitted. The erasure step of this store waits
 * until Slack answered every delete, and an administrator resolves a reply that Hephaestus could not delete. It holds no
 * table: the copies stay in {@code feedback_copy}, and the request keeps each delete's outcome. With Slack off on this
 * server, it freezes nothing, and the replies stay the administrator's.
 */
final class SlackReplyDeletionPersonDataStore implements PersonDataContributor {
    private final ExternalFeedbackPersonDataStore copies;
    private final ObjectProvider<SlackReplyDeletion> deletion;

    SlackReplyDeletionPersonDataStore(
            ExternalFeedbackPersonDataStore copies, ObjectProvider<SlackReplyDeletion> deletion) {
        this.copies = copies;
        this.deletion = deletion;
    }

    @Override
    public String store() {
        return SlackReplyDeletion.STORE;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        if (deletion.getIfAvailable() == null) return new PersonDataSelection(List.of());
        return new PersonDataSelection(copies.deletableSlackReplies(copies.select(person)).stream()
                .map(reply -> new PersonDataSelection.RowKey(
                        Map.of("workspace_id", Long.toString(reply.workspaceId()), "locator", reply.locator())))
                .toList());
    }

    /**
     * Live: an erasure frozen before this store existed takes an empty selection for it and keeps the old rule, which
     * listed every reply for the administrator. The copies that name the replies are frozen in {@code feedback_copy},
     * whose revision refuses a changed preview.
     */
    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    /** The copies and their locators are exported with {@code feedback_copy}. */
    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        return List.of();
    }

    /** Slack deleted the replies before this step, and the request's completion drops their record. */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return selection.rows().size();
    }

    /** Before {@code feedback_copy} (-210), whose step deletes the copies that named the replies. */
    @Override
    public int getOrder() {
        return -211;
    }
}
