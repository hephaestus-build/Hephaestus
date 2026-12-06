package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The conversation rows that one transaction deleted, by id only, as {@link
 * PrivacyJournalKind#CONVERSATION_ENTRIES_DELETED} records them and recovery deletes them again.
 *
 * @param workspaceId the workspace of the legacy conversation rows; none for the person's own mentor rows
 * @param entryIds legacy conversation entries deleted, as the final set: recovery adds no reader to it
 * @param residueIds legacy conversation entries cleared to rows without words
 * @param conversationIds legacy conversations deleted; recovery deletes one only while it is empty
 * @param mentorMessageIds the mentor's message rows deleted
 * @param mentorPlaceIds the mentor's place rows deleted, with their messages
 * @param mentorSourceIds the mentor's question sources whose tombstone stays, so a retried ask does not ask again
 * @param mentorRequestIds the mentor's requests stopped, so nothing more is sent for them
 */
public record ConversationEntriesDeleted(
        @Nullable Long workspaceId,
        List<UUID> entryIds,
        List<UUID> residueIds,
        List<UUID> conversationIds,
        List<UUID> mentorMessageIds,
        List<UUID> mentorPlaceIds,
        List<UUID> mentorSourceIds,
        List<UUID> mentorRequestIds) {

    /** Why the rows were deleted. */
    public enum Reason {
        /** The person deleted a question, or a whole conversation. */
        PERSON_DELETE,
        /** The source that the rows used ended. */
        SOURCE_ENDED
    }

    /** At most this many ids in one fact, as one redaction statement takes. */
    public static final int MAX_IDS = 1_000;

    public ConversationEntriesDeleted {
        entryIds = List.copyOf(entryIds);
        residueIds = List.copyOf(residueIds);
        conversationIds = List.copyOf(conversationIds);
        mentorMessageIds = List.copyOf(mentorMessageIds);
        mentorPlaceIds = List.copyOf(mentorPlaceIds);
        mentorSourceIds = List.copyOf(mentorSourceIds);
        mentorRequestIds = List.copyOf(mentorRequestIds);
        boolean legacy = !entryIds.isEmpty() || !residueIds.isEmpty() || !conversationIds.isEmpty();
        if (legacy && workspaceId == null) {
            throw new IllegalArgumentException("Legacy conversation rows belong to a workspace");
        }
    }

    /** Only the person's own mentor rows. */
    public static ConversationEntriesDeleted mentor(
            @Nullable Long workspaceId,
            List<UUID> messageIds,
            List<UUID> placeIds,
            List<UUID> sourceIds,
            List<UUID> requestIds) {
        return new ConversationEntriesDeleted(
                workspaceId, List.of(), List.of(), List.of(), messageIds, placeIds, sourceIds, requestIds);
    }

    /** Only the legacy conversation's rows of a workspace. */
    public static ConversationEntriesDeleted legacy(
            long workspaceId, List<UUID> entryIds, List<UUID> residueIds, List<UUID> conversationIds) {
        return new ConversationEntriesDeleted(
                workspaceId, entryIds, residueIds, conversationIds, List.of(), List.of(), List.of(), List.of());
    }

    public boolean isEmpty() {
        return entryIds.isEmpty()
                && residueIds.isEmpty()
                && conversationIds.isEmpty()
                && mentorMessageIds.isEmpty()
                && mentorPlaceIds.isEmpty()
                && mentorSourceIds.isEmpty()
                && mentorRequestIds.isEmpty();
    }

    /**
     * The references of the facts that record this deletion, with at most {@link #MAX_IDS} ids each. A deletion with
     * no id records nothing.
     *
     */
    public List<Map<String, Object>> facts(Reason reason) {
        List<Map<String, Object>> facts = new ArrayList<>();
        Map<String, List<UUID>> page = new LinkedHashMap<>();
        int ids = 0;
        for (var list : named().entrySet()) {
            for (UUID id : list.getValue()) {
                if (ids == MAX_IDS) {
                    facts.add(refs(page, reason));
                    page = new LinkedHashMap<>();
                    ids = 0;
                }
                page.computeIfAbsent(list.getKey(), name -> new ArrayList<>()).add(id);
                ids++;
            }
        }
        if (ids > 0) facts.add(refs(page, reason));
        return facts;
    }

    private Map<String, Object> refs(Map<String, List<UUID>> page, Reason reason) {
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("reason", reason.name());
        if (workspaceId != null) refs.put("workspaceId", workspaceId);
        page.forEach((name, ids) -> refs.put(name, List.copyOf(ids)));
        return refs;
    }

    private Map<String, List<UUID>> named() {
        Map<String, List<UUID>> lists = new LinkedHashMap<>();
        lists.put("entryIds", entryIds);
        lists.put("residueIds", residueIds);
        lists.put("conversationIds", conversationIds);
        lists.put("mentorMessageIds", mentorMessageIds);
        lists.put("mentorPlaceIds", mentorPlaceIds);
        lists.put("mentorSourceIds", mentorSourceIds);
        lists.put("mentorRequestIds", mentorRequestIds);
        return lists;
    }
}
