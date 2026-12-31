package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;

/**
 * Freezes the Slack replies that a person's erasure deletes (#5447 C1): one row key per reply, by its workspace and
 * locator. They are the replies that the person's feedback copies and the kept places of deleted copies name, and every
 * Hephaestus answer in the person's own DMs (#5842). The erasure takes them when it is admitted, and adds each reply
 * that Slack confirmed since. The erasure step of this store waits until Slack answered every delete, and an
 * administrator resolves a reply that Hephaestus could not delete. It holds no table: the rows stay in their own
 * stores, and the request keeps each delete's outcome. With Slack off on this server, it freezes no reply to delete, and
 * the replies stay the administrator's. It still freezes the line of the answers that Slack did not confirm: an answer
 * whose send never ended is in no other store.
 */
final class SlackReplyDeletionPersonDataStore implements PersonDataCatalog.Store {
    private final ExternalFeedbackPersonDataStore copies;
    private final FeedbackCopyLocationPersonDataStore places;
    private final RunningActions actions;
    private final ObjectProvider<SlackReplyDeletion> deletion;

    SlackReplyDeletionPersonDataStore(
            ExternalFeedbackPersonDataStore copies,
            FeedbackCopyLocationPersonDataStore places,
            RunningActions actions,
            ObjectProvider<SlackReplyDeletion> deletion) {
        this.actions = actions;
        this.copies = copies;
        this.places = places;
        this.deletion = deletion;
    }

    @Override
    public String store() {
        return SlackReplyDeletion.STORE;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        boolean deletes = deletion.getIfAvailable() != null;
        // Read pending writes before receipts. A send that ends between these reads has a receipt.
        var account = person.accountId();
        var pending = account == null
                ? List.<ExternalDelivery>of()
                : actions.overdueSlackReplies(account, RunningActions.SLACK_SEND_LIMIT);
        var messages = Stream.of(
                        copies.slackReplies(copies.select(person)),
                        places.externalDeliveries(places.select(person)),
                        pending)
                .flatMap(List::stream)
                .toList();
        return new PersonDataSelection(SlackReplyDeletion.grouped(messages).stream()
                .filter(answer -> (deletes && SlackReplyDeletion.namesMessage(answer.locator()))
                        || SlackReplyDeletion.listsUnconfirmed(answer.locator()))
                .map(reply -> new PersonDataSelection.RowKey(
                        Map.of("workspace_id", Long.toString(reply.workspaceId()), "locator", reply.locator())))
                .toList());
    }

    /**
     * It holds no row of its own. A reply that is left is named by a feedback copy, a place of one, or an answer location, and
     * their stores count it. This step then runs again before them.
     */
    @Override
    public PersonDataSelection left(PersonScope person) {
        return new PersonDataSelection(List.of());
    }

    /**
     * Live: the copies that name the replies are frozen in {@code feedback_copy}, whose revision refuses a changed
     * preview.
     */
    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    /** The copy and location stores control what the export can show. */
    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        return List.of();
    }

    /**
     * Slack deleted the replies before this step, or an administrator resolved them, and the request's completion drops
     * their record. The locations of the person's own answers go here: a send that ended after the admission has one
     * that only this step's selection names. An answer that this step did not settle keeps its location, and the
     * location step then stops.
     */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return 0;
        var settled = Set.copyOf(places.externalDeliveries(selection));
        // The line of a DM covers its possible posts only while it counts all of them.
        var lines = places.externalDeliveries(select(frozenScope)).stream()
                .filter(settled::contains)
                .flatMap(line -> Stream.ofNullable(SlackReplyDeletion.unconfirmedDm(line.locator()))
                        .map(dm -> new ExternalDelivery(line.workspaceId(), dm)))
                .collect(Collectors.toSet());
        places.forgetAnswers(frozenScope, answer -> {
            String dm = SlackReplyDeletion.unconfirmedDm(answer.locator());
            return settled.contains(answer)
                    || (dm != null && lines.contains(new ExternalDelivery(answer.workspaceId(), dm)));
        });
        return selection.rows().size();
    }
}
