package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class ExternalFeedbackPersonDataStore extends FeedbackPersonDataStore
        implements PersonConversationRedactionSeeds {
    private final NamedParameterJdbcTemplate jdbc;
    private final FeedbackCopyCleanupCustody custody;
    private final PersonFeedbackAnswerRedaction answers;
    private final FeedbackCopyLocations locations;
    private final ConversationContextLocks context;
    private final FeedbackCopyLocationPersonDataStore keptPlaces;

    ExternalFeedbackPersonDataStore(
            FeedbackCopyCleanupCustody custody,
            PersonFeedbackAnswerRedaction answers,
            FeedbackCopyLocations locations,
            ConversationContextLocks context,
            FeedbackCopyLocationPersonDataStore keptPlaces,
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String store,
            String table,
            String feedbackId,
            String personsFeedback,
            String columns) {
        super(jdbc, mapper, bindings, store, table, feedbackId, personsFeedback, columns);
        this.jdbc = jdbc;
        this.custody = custody;
        this.answers = answers;
        this.locations = locations;
        this.context = context;
        this.keptPlaces = keptPlaces;
    }

    /**
     * Redacts the answers that each copy names, then deletes the copies, in one transaction. A copy names its answer
     * by the receipt's entry and by the turn that claimed it, also when no receipt bound an entry (#5150). It holds the
     * context fence of the copies' workspaces before it reads the answers, as a channel erasure does before it reads
     * the copies, so the two never lock the trees and the copies in opposite orders. Before the redaction it keeps where
     * the copies are for the other people whose words they can hold, because their own erasure finds no copy any more
     * (#5584).
     */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        context.exclude(selection.rows().stream()
                .map(row -> Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id"))))
                .toList());
        // A check can have started since the preparation. This also locks the feedback, so none starts before the
        // delete.
        prepareErasure(selection, frozenScope);
        copyIds(selection).forEach((workspace, copies) -> {
            // Only the places kept here: another delete kept the place of a copy that is gone, and no one listed it.
            keptPlaces.forgetPerson(locations.keep(workspace, copies), frozenScope);
        });
        var claimed = claimedAnswers(selection, null);
        if (!claimed.isEmpty()) answers.redact(claimed);
        return copyIds(selection).entrySet().stream()
                .mapToLong(e -> custody.eraseSelected(e.getKey(), e.getValue()))
                .sum();
    }

    /** The answers in the owner's conversations that {@link #erase} will redact (#5668). */
    @Override
    public ConversationRedactionSeed pendingConversationRedaction(
            PersonDataSelection selection, PersonScope frozenScope, long ownerAccountId) {
        return claimedAnswers(selection, ownerAccountId);
    }

    private ConversationRedactionSeed claimedAnswers(PersonDataSelection selection, @Nullable Long ownerAccountId) {
        var turns = new LinkedHashMap<Long, Set<UUID>>();
        var entries = new LinkedHashSet<UUID>();
        for (var row : querySelected(
                "jsonb_build_object('workspaceId',t.workspace_id,'turn',t.conversation_turn_id,"
                        + "'entry',t.conversation_entry_id)::text",
                "feedback_copy t",
                selection)) {
            if (row.path("turn").isString())
                turns.computeIfAbsent(row.path("workspaceId").longValue(), workspace -> new LinkedHashSet<>())
                        .add(UUID.fromString(row.path("turn").asString()));
            if (row.path("entry").isString())
                entries.add(UUID.fromString(row.path("entry").asString()));
        }
        if (turns.isEmpty() && entries.isEmpty()) return ConversationRedactionSeed.NONE;
        return answers.claimedAnswers(turns, entries, ownerAccountId);
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        var selected = super.select(scope);
        return selected.withExternalDeliveryFacts(inspectionRows(selected));
    }

    @Override
    List<JsonNode> exportOwn(PersonDataSelection selection, PersonScope scope) {
        return querySelected(
                        "jsonb_build_object('id',t.id,'workspace_id',t.workspace_id,'feedback_id',t.feedback_id,'kind',t.kind,'position',t.position,'body',t.body,'path',t.path,'start_line',t.start_line,'end_line',t.end_line,'side',t.side,'stop_reason',coalesce(cp.stop_reason,t.stop_reason),'last_error',coalesce(cp.last_error,t.chat_last_error),'state',coalesce(cp.state,t.chat_state),'write_started_at',coalesce(cp.write_started_at,t.chat_write_started_at),'write_sent_at',cp.write_sent_at,'write_key',coalesce(cp.write_key,t.chat_write_key),'write_marker',cp.write_marker,'external_ref',cp.external_ref,'thread_ref',cp.thread_ref,'external_url',cp.external_url,'edited_ref',cp.edited_ref,'edited_url',cp.edited_url,'removal_asked_at',t.removal_asked_at,'conversation_turn_id',t.conversation_turn_id,'conversation_entry_id',t.conversation_entry_id,'created_at',t.created_at,'posted_at',coalesce(cp.posted_at,t.chat_posted_at))::text",
                        "feedback_copy t LEFT JOIN LATERAL public.comment_receipts(t.workspace_id,ARRAY[t.id]) cp ON cp.owner_id=t.feedback_id",
                        selection)
                .stream()
                .sorted(Comparator.comparing(row -> row.path("id").asString()))
                .toList();
    }

    private List<JsonNode> inspectionRows(PersonDataSelection selection) {
        return querySelected(
                "jsonb_build_object('id',t.id,'workspaceId',t.workspace_id,'state',coalesce(cp.state,t.chat_state),'readback',coalesce(cp.readback,t.chat_readback),'lastError',coalesce(cp.last_error,t.chat_last_error),'feedbackId',t.feedback_id,'writeStartedAt',coalesce(cp.write_started_at,t.chat_write_started_at),'writeSentAt',cp.write_sent_at,'writeMarker',cp.write_marker,'externalRef',cp.external_ref,'externalUrl',cp.external_url,'postedAt',coalesce(cp.posted_at,t.chat_posted_at))::text",
                "feedback_copy t LEFT JOIN LATERAL public.comment_receipts(t.workspace_id,ARRAY[t.id]) cp ON cp.owner_id=t.feedback_id",
                selection);
    }

    @Override
    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
        var byWorkspace = inspectionRows(selection).stream()
                .collect(Collectors.groupingBy(row -> row.path("workspaceId").longValue()));
        byWorkspace.forEach((workspace, rows) -> custody.requireAcknowledged(
                workspace,
                rows.stream()
                        .map(row -> UUID.fromString(row.path("feedbackId").asString()))
                        .distinct()
                        .toList()));
    }

    /** Where each selected copy is, by copy ID. A copy that is gone is absent. */
    private Map<UUID, FeedbackCopyLocations.Place> places(PersonDataSelection selection) {
        var places = new LinkedHashMap<UUID, FeedbackCopyLocations.Place>();
        copyIds(selection).forEach((workspace, copies) -> places.putAll(locations.of(workspace, copies)));
        return places;
    }

    private static Map<Long, List<UUID>> copyIds(PersonDataSelection selection) {
        return selection.rows().stream()
                .map(PersonDataSelection.RowKey::columns)
                .collect(Collectors.groupingBy(
                        row -> Long.valueOf(Objects.requireNonNull(row.get("workspace_id"))),
                        TreeMap::new,
                        Collectors.mapping(
                                row -> UUID.fromString(Objects.requireNonNull(row.get("id"))), Collectors.toList())));
    }

    /**
     * The Slack replies of the selected copies that name one message, which Hephaestus can delete itself (#5447 C1). The
     * erasure freezes them in their own store, so a later change of the conversation rows does not change them.
     */
    List<ExternalDelivery> deletableSlackReplies(PersonDataSelection selection) {
        var deletable = new ArrayList<ExternalDelivery>();
        copyIds(selection)
                .forEach((workspace, copies) -> locations.of(workspace, copies).values().stream()
                        .map(FeedbackCopyLocations.Place::slackReply)
                        .filter(reply -> reply != null && SlackReplyDeletion.namesMessage(reply))
                        .forEach(reply ->
                                deletable.add(new ExternalDelivery(workspace, Objects.requireNonNull(reply)))));
        return deletable.stream().distinct().toList();
    }

    /**
     * Every copy that may hold the person's words outside Hephaestus, by its locator. A conversation copy that a receipt
     * delivered or settled unconfirmed is outside only in a Slack reply; otherwise the erasure redacts the answers of its
     * turn. An edit that no read proved is in the comment that it names, whichever words that comment holds. A copy that a
     * readback could not settle may be on its work, so it is listed with that work for the administrator to look. Any
     * other write that started and never posted refuses, because the readback can still say where its words are. The
     * refusal carries every copy, so the request page lists the unresolved ones beside the others.
     */
    @Override
    public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        var deliveries = new ArrayList<ExternalDelivery>();
        var withoutAnswer = new ArrayList<ExternalDelivery>();
        var waiting = new LinkedHashMap<Long, Set<UUID>>();
        @Nullable PersonDataCopyUnresolved refusal = null;
        var places = places(selection);
        for (var row : inspectionRows(selection)) {
            boolean absent = FeedbackCopyReadback.ABSENT
                    .name()
                    .equals(row.path("readback").asString());
            boolean uncertain = !absent
                    && !row.path("writeStartedAt").isNull()
                    && row.path("postedAt").isNull();
            var place = places.get(UUID.fromString(row.path("id").asString()));
            String locator = place == null ? null : place.locator();
            if (locator != null)
                deliveries.add(new ExternalDelivery(row.path("workspaceId").asLong(), locator));
            else if (uncertain && (place == null || !place.settledAnswer())) {
                var unresolvedCopy = unresolved(row);
                // The reason names a copy that can still settle, if there is one.
                if (refusal == null || (!refusal.settles() && unresolvedCopy.settles())) refusal = unresolvedCopy;
                deliveries.addAll(unresolvedCopy.copies());
                withoutAnswer.addAll(unresolvedCopy.withoutAnswer());
                if (unresolvedCopy.settles() && row.path("feedbackId").isString())
                    waiting.computeIfAbsent(row.path("workspaceId").asLong(), workspace -> new LinkedHashSet<>())
                            .add(UUID.fromString(row.path("feedbackId").asString()));
            }
        }
        var listed = deliveries.stream().distinct().toList();
        if (refusal != null)
            throw new PersonDataCopyUnresolved(
                    Objects.requireNonNull(refusal.getReason()),
                    listed,
                    withoutAnswer,
                    refusal.settles(),
                    () -> waiting.forEach(custody::check));
        return listed;
    }

    /** The refusal that every waiter on a copy's cleanup receipt gives, with the review of the copy's feedback. */
    private PersonDataCopyUnresolved unresolved(JsonNode row) {
        long workspaceId = row.path("workspaceId").asLong();
        var feedbackId = row.path("feedbackId");
        String feedback = feedbackId.isString() ? feedbackId.asString() : "";
        String copy = row.path("id").asString();
        var found = jdbc.queryForList(
                "SELECT f.review_id,c.kind FROM feedback_copy c JOIN feedback f ON f.id=c.feedback_id"
                        + " AND f.workspace_id=c.workspace_id WHERE c.id=CAST(:copy AS uuid) AND c.workspace_id=:workspace",
                Map.of("copy", copy, "workspace", workspaceId));
        @Nullable Object reviewId = found.isEmpty() ? null : found.getFirst().get("review_id");
        @Nullable Object kind = found.isEmpty() ? null : found.getFirst().get("kind");
        var refusal = FeedbackCopyCleanupCustody.unresolvedCopy(
                workspaceId,
                reviewId == null ? null : reviewId.toString(),
                feedback,
                copy,
                kind == null ? null : FeedbackCopyKind.valueOf(kind.toString()));
        // A settled conversation copy gets here only without its turn: the others have a place that says so.
        return FeedbackCopyKind.CHAT_TURN.name().equals(kind)
                        && row.path("lastError").isString()
                ? new PersonDataCopyUnresolved(
                        Objects.requireNonNull(refusal.getReason()),
                        refusal.copies(),
                        refusal.copies(),
                        false,
                        () -> {})
                : refusal;
    }
}
