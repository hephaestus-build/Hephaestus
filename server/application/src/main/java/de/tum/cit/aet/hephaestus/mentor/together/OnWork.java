package de.tum.cit.aet.hephaestus.mentor.together;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the work session of an item can read and send there. The session decides, and only {@link #say} sends feedback to
 * the work of an item: no review and no plan does.
 */
public interface OnWork {
    /**
     * @param findings the words of each problem that may be written on the work now
     * @param blocked why the other open entries may not be said there now. It names no private cause
     */
    record View(Map<UUID, Finding> findings, Map<EntryKey, String> blocked) {}

    /** @param quotes the exact words of the work that the finding rests on */
    record Finding(
            String practice,
            String severity,
            String statement,
            @Nullable String why,
            @Nullable String nextStep,
            List<Quote> quotes) {}

    record Quote(@Nullable String path, @Nullable Integer line, String text) {}

    View view(long workspaceId, long itemId, Picture plan);

    /**
     * Sends what the session decided, or refuses with the reason. The same key a second time answers what became of the
     * first send and sends nothing.
     *
     * @param action the action that the integration of the item declares, with its inputs by name
     */
    Answer<Intent> say(long workspaceId, long itemId, ItemSends.Send send, String action, Map<String, String> inputs);
}
