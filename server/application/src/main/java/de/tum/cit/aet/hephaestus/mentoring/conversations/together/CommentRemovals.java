package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters.Writers;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The comments that the author of the work wants off it. Such a removal is a saved send like each other one, so one
 * comment is removed by one writer at a time. No news stops it, because it is the wish of a person about their own work.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CommentRemovals {
    private static final String COMMENT = "comment:";

    private final PlanLock locks;
    private final SendIntentRepository intentRows;

    /**
     * @param told for each entry the key of the last send that told it on the work
     * @param asked for each comment the last removal that the author asked for, by its id in the tool
     * @param receipts for each confirmed send on the work the id of its comment in the tool, the oldest send first
     * @param gone the ids of the comments whose removal the tool confirmed
     */
    public record Comments(
            Map<EntryKey, String> told, Map<String, Intent> asked, Map<String, String> receipts, Set<String> gone) {}

    @Transactional(readOnly = true)
    public Comments of(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        return read(workspaceId, itemId);
    }

    /** The caller has bound the workspace. */
    private Comments read(long workspaceId, long itemId) {
        Map<EntryKey, String> told = new LinkedHashMap<>();
        Map<String, Intent> asked = new HashMap<>();
        Map<String, String> receipts = new LinkedHashMap<>();
        Set<String> gone = new HashSet<>();
        intentRows.of(workspaceId, itemId).stream()
                .map(SendIntent::intent)
                .sorted(Comparator.comparingLong(Intent::seen))
                .forEach(intent -> {
                    boolean confirmed = intent.state() == Intent.State.CONFIRMED;
                    boolean author = intent.by().equals(Sessions.AUTHOR);
                    if (author || intent.by().equals(Sessions.ERASURE)) {
                        for (String ground : intent.dependsOn()) {
                            String comment = ground.substring(COMMENT.length());
                            if (author) asked.put(comment, intent);
                            if (confirmed) gone.add(comment);
                        }
                    } else if (confirmed && intent.kind() == Intent.Kind.TELL) {
                        intent.covers().forEach(key -> told.put(key, intent.key()));
                        if (intent.receipt() != null) receipts.put(intent.key(), intent.receipt());
                    }
                });
        return new Comments(told, asked, receipts, gone);
    }

    /** @param receipt the id of the comment in its tool, or null while the tool did not confirm it yet */
    public record Resting(long itemId, @Nullable String receipt) {}

    /**
     * The comments of this workspace that can rest on what is forgotten.
     *
     * @param items for each item, since when it showed that
     * @param to the end of the looks that could still show it
     */
    @Transactional(readOnly = true)
    public List<Resting> restingOn(long workspaceId, Map<Long, Instant> items, Instant to) {
        locks.bind(workspaceId);
        Map<String, Instant> looked = new HashMap<>();
        items.forEach((item, since) -> looked.put(Looked.item(item), since));
        // Nobody can say what such a look showed.
        looked.put(Looked.unknown(workspaceId), Collections.min(items.values()));
        List<String> names = List.copyOf(looked.keySet());
        return intentRows
                .restingOn(
                        workspaceId,
                        names.toArray(String[]::new),
                        names.stream().map(looked::get).map(String::valueOf).toArray(String[]::new),
                        to)
                .stream()
                .map(row -> new Resting(row.getItemId(), row.getReceipt()))
                .toList();
    }

    /**
     * Saves the removal of a comment and holds the entries that it told.
     *
     * @return false when another send holds one of them, and then nothing is saved
     */
    @Transactional
    public boolean save(long workspaceId, long itemId, String key, List<EntryKey> covers) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        List<FeedbackDelivery> held = new ArrayList<>();
        for (EntryKey cover : covers) {
            FeedbackDelivery entry = step.entries.get(cover);
            if (entry == null || entry.getState() != Entry.State.SAID) return false;
            held.add(entry);
        }
        intentRows.save(new SendIntent(
                workspaceId,
                itemId,
                key,
                Sessions.AUTHOR,
                Intent.Kind.TAKE_BACK,
                covers,
                covers.stream().map(_ -> List.<String>of()).toList(),
                comments(workspaceId, itemId, covers),
                step.n(),
                new Writers(Set.of(), Set.of()),
                Set.of()));
        held.forEach(entry -> entry.saying(key));
        step.arrive(
                "removal:" + key,
                "the author asked to remove the comment",
                covers.stream().map(Touch::entry).toList(),
                Stops.NEVER,
                null);
        return true;
    }

    /**
     * Saves that a comment must go because of an erasure or a deletion, and holds the entries that it tells.
     *
     * @param receipt the id of the comment in its tool
     * @return false when the comment is removed or its removal was tried already, and then nothing is saved
     * @throws ConcurrencyFailureException when a send changes the comment now
     */
    @Transactional
    public boolean saveErasure(long workspaceId, long itemId, String key, String receipt) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        boolean tried = intentRows.of(workspaceId, itemId).stream()
                .filter(intent -> intent.getKind() == Intent.Kind.TAKE_BACK
                        && intent.grounds().contains(comment(receipt)))
                .anyMatch(intent -> intent.getState() == Intent.State.CONFIRMED
                        || intent.open()
                        || intent.getBy().equals(Sessions.ERASURE));
        if (tried) return false;
        Map<String, String> receipts = receipts(workspaceId, itemId);
        List<FeedbackDelivery> held = new ArrayList<>();
        read(workspaceId, itemId).told().forEach((cover, told) -> {
            FeedbackDelivery entry = step.entries.get(cover);
            if (entry == null || !receipt.equals(receipts.get(told))) return;
            if (entry.getState() == Entry.State.SAYING)
                throw new ConcurrencyFailureException("A send changes the comment now");
            if (entry.getState() == Entry.State.SAID) held.add(entry);
        });
        List<EntryKey> covers = held.stream().map(FeedbackDelivery::key).toList();
        intentRows.save(new SendIntent(
                workspaceId,
                itemId,
                key,
                Sessions.ERASURE,
                Intent.Kind.TAKE_BACK,
                covers,
                covers.stream().map(_ -> List.<String>of()).toList(),
                List.of(comment(receipt)),
                step.n(),
                new Writers(Set.of(), Set.of()),
                Set.of()));
        held.forEach(entry -> entry.saying(key));
        step.arrive(
                "removal:" + key,
                "Hephaestus removes one of its comments",
                covers.stream().map(Touch::entry).toList(),
                Stops.NEVER,
                null);
        return true;
    }

    /** What a removal names as the comment that it takes back. {@code person_resting_comments} reads it too. */
    private static String comment(String receipt) {
        return COMMENT + receipt;
    }

    private List<String> comments(long workspaceId, long itemId, List<EntryKey> covers) {
        Map<String, String> receipts = receipts(workspaceId, itemId);
        Map<EntryKey, String> told = read(workspaceId, itemId).told();
        return covers.stream()
                .map(cover -> receipts.get(told.get(cover)))
                .filter(Objects::nonNull)
                .distinct()
                .map(CommentRemovals::comment)
                .toList();
    }

    /** By the key of each send that a tool confirmed. */
    private Map<String, String> receipts(long workspaceId, long itemId) {
        Map<String, String> receipts = new HashMap<>();
        for (SendIntent intent : intentRows.of(workspaceId, itemId))
            if (intent.getReceipt() != null) receipts.put(intent.intent().key(), intent.getReceipt());
        return receipts;
    }
}
