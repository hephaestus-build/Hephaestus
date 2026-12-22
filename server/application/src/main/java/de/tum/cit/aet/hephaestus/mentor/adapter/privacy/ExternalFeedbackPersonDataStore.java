package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private final PersonConversationReplies replies;
    private final ConversationContextLocks context;

    ExternalFeedbackPersonDataStore(
            FeedbackCopyCleanupCustody custody,
            PersonFeedbackAnswerRedaction answers,
            PersonConversationReplies replies,
            ConversationContextLocks context,
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String store,
            String table,
            String feedbackId,
            String personsFeedback,
            String columns,
            int order) {
        super(jdbc, mapper, bindings, store, table, feedbackId, personsFeedback, columns, order);
        this.jdbc = jdbc;
        this.custody = custody;
        this.answers = answers;
        this.replies = replies;
        this.context = context;
    }

    /**
     * Redacts the answers that each copy names, then deletes the copies, in one transaction. A copy names its answer
     * by the receipt's entry and by the turn that claimed it, also when no receipt bound an entry (#5150). It holds the
     * context fence of the copies' workspaces before it reads the answers, as a channel erasure does before it reads
     * the copies, so the two never lock the trees and the copies in opposite orders.
     */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        context.exclude(selection.rows().stream()
                .map(row -> Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id"))))
                .toList());
        var claimed = claimedAnswers(selection, null);
        if (!claimed.isEmpty()) answers.redact(claimed);
        return super.erase(selection, frozenScope);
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

    private List<JsonNode> inspectionRows(PersonDataSelection selection) {
        return querySelected(
                "jsonb_build_object('id',t.id,'workspaceId',t.workspace_id,'state',t.state,'readback',t.readback,'lastError',t.last_error,'feedbackId',t.feedback_id,'writeStartedAt',t.write_started_at,'writeSentAt',t.write_sent_at,'writeMarker',t.write_marker,'externalRef',t.external_ref,'externalUrl',t.external_url,'postedAt',t.posted_at)::text",
                "feedback_copy t",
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

    /**
     * The conversation copies whose words may be in a Slack reply, by copy id, with their claim: a copy that a receipt
     * delivered, and one that it settled without posting or proving absent (#5447, #5440). A receipt that does not post a
     * copy always records why; a claim leaves {@code last_error} empty. The revision of a selection reads
     * {@link #inspectionRows} only, so a replica without this rule computes the same one.
     */
    private Map<String, Settled> settledConversationCopies(PersonDataSelection selection) {
        var settled = new LinkedHashMap<String, Settled>();
        for (var row : querySelected(
                "jsonb_build_object('id',t.id,'workspaceId',t.workspace_id,'kind',t.kind,'turn',t.conversation_turn_id,"
                        + "'claimedAt',t.write_started_at,'posted',t.posted_at IS NOT NULL,"
                        + "'absent',COALESCE(t.readback,'')='ABSENT','settled',t.last_error IS NOT NULL)::text",
                "feedback_copy t",
                selection)) {
            if (FeedbackCopyKind.CHAT_TURN.name().equals(row.path("kind").asString())
                    && !row.path("absent").booleanValue()
                    && (row.path("posted").booleanValue() || row.path("settled").booleanValue())
                    && row.path("turn").isString()
                    && row.path("claimedAt").isString())
                settled.put(
                        row.path("id").asString(),
                        new Settled(
                                row.path("workspaceId").longValue(),
                                new PersonConversationReplies.Claim(
                                        UUID.fromString(row.path("turn").asString()),
                                        OffsetDateTime.parse(
                                                        row.path("claimedAt").asString())
                                                .toInstant())));
        }
        return settled;
    }

    private record Settled(long workspaceId, PersonConversationReplies.Claim claim) {}

    /**
     * The Slack reply that may hold each settled copy's words, by copy id. A copy whose words stayed in Hephaestus is
     * absent.
     */
    private Map<String, String> slackReplies(Map<String, Settled> settled) {
        var byWorkspace = new LinkedHashMap<Long, List<PersonConversationReplies.Claim>>();
        settled.values()
                .forEach(copy -> byWorkspace
                        .computeIfAbsent(copy.workspaceId(), workspace -> new ArrayList<>())
                        .add(copy.claim()));
        var located = new HashMap<Long, Map<PersonConversationReplies.Claim, String>>();
        byWorkspace.forEach((workspace, claims) -> located.put(workspace, replies.slackReplies(workspace, claims)));
        var byCopy = new HashMap<String, String>();
        settled.forEach((copy, claim) -> {
            String reply = located.getOrDefault(claim.workspaceId(), Map.of()).get(claim.claim());
            if (reply != null) byCopy.put(copy, reply);
        });
        return byCopy;
    }

    /**
     * The Slack replies of the selected copies that name one message, which Hephaestus can delete itself (#5447 C1). The
     * erasure freezes them in their own store, so a later change of the conversation rows does not change them.
     */
    List<ExternalDelivery> deletableSlackReplies(PersonDataSelection selection) {
        var settled = settledConversationCopies(selection);
        var located = slackReplies(settled);
        var replies = new ArrayList<ExternalDelivery>();
        settled.forEach((copy, claim) -> {
            String reply = located.get(copy);
            if (reply != null && SlackReplyDeletion.namesMessage(reply))
                replies.add(new ExternalDelivery(claim.workspaceId(), reply));
        });
        return replies.stream().distinct().toList();
    }

    /**
     * Every copy that may hold the person's words outside Hephaestus, by its locator. A conversation copy that a receipt
     * delivered or settled unconfirmed is outside only in a Slack reply; otherwise the erasure redacts the answers of its
     * turn. An edit that no read proved is in the comment that it names, whichever words that comment holds. Any other
     * write that started and never posted refuses, because nothing can say where its words are. The
     * refusal carries every copy, so the request page lists the unresolved ones beside the others.
     */
    @Override
    public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        var deliveries = new ArrayList<ExternalDelivery>();
        var withoutAnswer = new ArrayList<ExternalDelivery>();
        @Nullable PersonDataCopyUnresolved refusal = null;
        var settled = settledConversationCopies(selection);
        var slack = slackReplies(settled);
        var edited = editedComments(selection);
        for (var row : inspectionRows(selection)) {
            boolean absent = FeedbackCopyReadback.ABSENT
                    .name()
                    .equals(row.path("readback").asString());
            boolean uncertain = !absent
                    && !row.path("writeStartedAt").isNull()
                    && row.path("postedAt").isNull();
            String copy = row.path("id").asString();
            String locator = locator(row.path("externalUrl"), row.path("externalRef"));
            if (locator == null && uncertain) locator = edited.get(copy);
            String reply = slack.get(copy);
            if (locator != null)
                deliveries.add(new ExternalDelivery(row.path("workspaceId").asLong(), locator));
            else if (reply != null)
                deliveries.add(new ExternalDelivery(row.path("workspaceId").asLong(), reply));
            else if (uncertain && !settled.containsKey(copy)) {
                var unresolvedCopy = unresolved(row);
                // The reason names a copy that can still settle, if there is one.
                if (refusal == null || (!refusal.settles() && unresolvedCopy.settles())) refusal = unresolvedCopy;
                deliveries.addAll(unresolvedCopy.copies());
                withoutAnswer.addAll(unresolvedCopy.withoutAnswer());
            }
        }
        var listed = deliveries.stream().distinct().toList();
        if (refusal != null)
            throw new PersonDataCopyUnresolved(
                    Objects.requireNonNull(refusal.getReason()), listed, withoutAnswer, refusal.settles());
        return listed;
    }

    /**
     * The comment that each edit names, by copy id. It is not in {@link #inspectionRows}: the revision of a selection
     * reads only those, so a replica of the previous release computes the same one.
     */
    private Map<String, String> editedComments(PersonDataSelection selection) {
        var edited = new HashMap<String, String>();
        for (var row : querySelected(
                "jsonb_build_object('id',t.id,'url',t.edited_url,'ref',t.edited_ref)::text",
                "feedback_copy t",
                selection)) {
            String locator = locator(row.path("url"), row.path("ref"));
            if (locator != null) edited.put(row.path("id").asString(), locator);
        }
        return edited;
    }

    private static @Nullable String locator(JsonNode url, JsonNode ref) {
        if (url.isString() && !url.asString().isBlank()) return url.asString();
        return ref.isString() && !ref.asString().isBlank() ? ref.asString() : null;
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
        // A settled conversation copy gets here only without its turn: settledConversationCopies holds the others.
        return FeedbackCopyKind.CHAT_TURN.name().equals(kind)
                        && row.path("lastError").isString()
                ? new PersonDataCopyUnresolved(
                        Objects.requireNonNull(refusal.getReason()), refusal.copies(), refusal.copies(), false)
                : refusal;
    }
}
