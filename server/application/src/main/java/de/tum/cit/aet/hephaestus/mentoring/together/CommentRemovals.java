package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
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
    private final PlanLock locks;
    private final SendIntentRepository intentRows;

    /**
     * @param told for each entry the key of the last send that told it on the work
     * @param asked for each entry the last removal that the author asked for
     */
    public record Comments(Map<EntryKey, String> told, Map<EntryKey, Intent> asked) {}

    @Transactional(readOnly = true)
    public Comments of(long workspaceId, long itemId) {
        locks.bind(workspaceId);
        Map<EntryKey, String> told = new LinkedHashMap<>();
        Map<EntryKey, Intent> asked = new LinkedHashMap<>();
        intentRows.of(workspaceId, itemId).stream()
                .map(SendIntent::intent)
                .sorted(Comparator.comparingLong(Intent::seen))
                .forEach(intent -> {
                    for (EntryKey key : intent.covers()) {
                        if (intent.by().equals(Sessions.AUTHOR)) asked.put(key, intent);
                        else if (intent.kind() == Intent.Kind.TELL && intent.state() == Intent.State.CONFIRMED)
                            told.put(key, intent.key());
                    }
                });
        return new Comments(told, asked);
    }

    /**
     * Saves the removal of a comment and holds the entries that it told.
     *
     * @return false when another send holds one of them, and then nothing is saved
     */
    @Transactional
    public boolean save(long workspaceId, long itemId, String key, List<EntryKey> covers) {
        PlanLock.Step step = locks.lock(workspaceId, itemId);
        List<PlanEntry> held = new ArrayList<>();
        for (EntryKey cover : covers) {
            PlanEntry entry = step.entries.get(cover);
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
                List.of(),
                step.n()));
        held.forEach(entry -> entry.saying(key));
        step.arrive(
                "removal:" + key,
                "the author asked to remove the comment",
                covers.stream().map(Touch::entry).toList(),
                Stops.NEVER,
                null);
        return true;
    }
}
