package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;

/**
 * Freezes the Slack replies that a person's erasure deletes (#5447 C1): one row key per reply, by its workspace and
 * locator. They are the replies that the person's feedback copies and the kept places of deleted copies name, and every
 * Hephaestus answer in the person's own DMs (#5842). The erasure takes them when it is admitted, and adds each reply
 * that Slack confirmed since. The erasure step of this store waits until Slack answered every delete, and an
 * administrator resolves a reply that Hephaestus could not delete. It holds no table: the rows stay in their own
 * stores, and the request keeps each delete's outcome. With Slack off on this server, it freezes nothing, and the
 * replies stay the administrator's.
 */
final class SlackReplyDeletionPersonDataStore implements PersonDataContributor {
    private final ExternalFeedbackPersonDataStore copies;
    private final PersonConversationReplies replies;
    private final FeedbackCopyLocationPersonDataStore places;
    private final ObjectProvider<SlackReplyDeletion> deletion;

    SlackReplyDeletionPersonDataStore(
            ExternalFeedbackPersonDataStore copies,
            PersonConversationReplies replies,
            FeedbackCopyLocationPersonDataStore places,
            ObjectProvider<SlackReplyDeletion> deletion) {
        this.copies = copies;
        this.replies = replies;
        this.places = places;
        this.deletion = deletion;
    }

    @Override
    public String store() {
        return SlackReplyDeletion.STORE;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        if (deletion.getIfAvailable() == null) return new PersonDataSelection(List.of());
        Long account = person.accountId();
        var own = account == null ? List.<ExternalDelivery>of() : replies.ownAnswers(account);
        return new PersonDataSelection(Stream.of(
                        copies.deletableSlackReplies(copies.select(person)).stream(),
                        places.deletableSlackReplies(places.select(person)).stream(),
                        own.stream()
                                .filter(answer -> SlackReplyDeletion.namesMessage(answer.locator())
                                        || SlackReplyDeletion.listsUnconfirmed(answer.locator())))
                .flatMap(stream -> stream)
                .distinct()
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

    /** The copies and the answers are exported with {@code feedback_copy} and {@code conversation_entry}. */
    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        return List.of();
    }

    /** Slack deleted the replies before this step, and the request's completion drops their record. */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return selection.rows().size();
    }

    /** Before {@code feedback_copy} (-210) and {@code conversation_entry} (-110), whose rows name the replies. */
    @Override
    public int getOrder() {
        return -211;
    }
}
