package de.tum.cit.aet.hephaestus.mentoring.conversation;

import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.SurfaceRemovals;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The order in which a conversation's entries were read: grouped by turn, so a follow-up asked while a turn ran follows
 * that turn's answer, and an entry written outside a turn never splits a tool call from its result. A summary records
 * which entries of that order it replaces, so that the erasure of one of them reaches the summary.
 */
@Component
@RequiredArgsConstructor
public class ConversationContextPathBuilder {

    private final ConversationEntryRepository entries;
    private final SurfaceRemovals removals;

    record Coverage(@Nullable Long fromSeq, @Nullable Long toSeq) {}

    /** One entry without its payload: enough to order it. */
    record Head(
            UUID id,
            UUID conversationId,
            long seq,
            ConversationEntry.Kind kind,
            ConversationEntry.Surface surface,
            @Nullable UUID turnId,
            String piId,
            @Nullable String firstKeptEntryId,
            boolean omitted) {

        Object group() {
            UUID turn = turnId;
            return turn != null ? turn : id;
        }
    }

    /** Which of the conversation's own entries a summary that keeps {@code firstKeptEntryId} replaces. */
    Coverage coverage(Conversation conversation, @Nullable String firstKeptEntryId) {
        List<Head> visible = visible(conversation);
        int firstKept = indexOf(visible, firstKeptEntryId);
        Long from = null;
        Long to = null;
        for (Head head : visible.subList(0, firstKept < 0 ? visible.size() : firstKept)) {
            if (head.conversationId().equals(conversation.getId())) {
                from = from == null ? head.seq() : Math.min(from, head.seq());
                to = to == null ? head.seq() : Math.max(to, head.seq());
            }
        }
        return new Coverage(from, to);
    }

    /** Every entry the conversation can see, in the order they were read. */
    private List<Head> visible(Conversation conversation) {
        UUID parentConversation = conversation.getParentConversationId();
        UUID parentEntry = conversation.getParentEntryId();
        if (parentConversation == null || parentEntry == null) {
            return grouped(heads(conversation.getWorkspaceId(), conversation.getId()));
        }
        List<Head> main = grouped(heads(conversation.getWorkspaceId(), parentConversation));
        List<Head> path = new ArrayList<>();
        for (Head head : main) {
            path.add(head);
            if (head.id().equals(parentEntry)) {
                break;
            }
        }
        path.addAll(grouped(heads(conversation.getWorkspaceId(), conversation.getId())));
        return path;
    }

    private List<Head> heads(long workspaceId, UUID conversationId) {
        return entries
                .findHeadsByWorkspaceIdAndConversationId(
                        workspaceId,
                        conversationId,
                        removals.removedAt(workspaceId).orElse(null))
                .stream()
                .map(row -> {
                    String piId = row.getPiId();
                    return new Head(
                            row.getId(),
                            row.getConversationId(),
                            row.getSeq(),
                            ConversationEntry.Kind.valueOf(row.getKind()),
                            ConversationEntry.Surface.valueOf(row.getSurface()),
                            row.getTurnId(),
                            piId != null ? piId : row.getId().toString(),
                            row.getFirstKept(),
                            Boolean.TRUE.equals(row.getOmitted()));
                })
                .toList();
    }

    /** Groups a conversation's entries (in sequence order) by turn; groups keep the order of their first entry. */
    private static List<Head> grouped(List<Head> bySeq) {
        Map<Object, List<Head>> groups = new LinkedHashMap<>();
        for (Head head : bySeq) {
            groups.computeIfAbsent(head.group(), key -> new ArrayList<>()).add(head);
        }
        return groups.values().stream().flatMap(List::stream).toList();
    }

    private static int indexOf(List<Head> heads, @Nullable String piId) {
        if (piId == null) {
            return -1;
        }
        for (int i = 0; i < heads.size(); i++) {
            if (heads.get(i).piId().equals(piId)) {
                return i;
            }
        }
        return -1;
    }
}
