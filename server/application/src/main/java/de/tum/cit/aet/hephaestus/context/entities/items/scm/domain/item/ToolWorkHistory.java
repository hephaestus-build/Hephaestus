package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows.Account;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What happened to the work of one tool and what was said on its lines. All that {@link ToolWorkRows} says holds here too. */
public interface ToolWorkHistory {
    /**
     * What happened, latest first, as the rows say it now. It is not a complete history: of a state that came back, such as
     * a second close, a tool can keep only the last one.
     */
    List<Event> history(ItemKind kind, long sourceId, int offset, int maximum);

    /** The comments on lines of a pull request, latest first. */
    List<Reply> replies(long sourceId, int maximum);

    /**
     * @param id names the row, such as {@code review:12}
     * @param kind a code of the activity words of the tool ({@link ScmManifest})
     * @param threadId the discussion on lines that a comment belongs to
     * @param decision the state of a review that still counts
     */
    record Event(
            String id,
            String kind,
            Instant at,
            @Nullable Account actor,
            @Nullable String body,
            @Nullable String path,
            @Nullable Integer line,
            @Nullable String threadId,
            @Nullable String decision,
            @Nullable String url) {}

    /**
     * @param threadId the tool's id of the discussion, which Hephaestus reads too, or the id of the row if the tool gave
     *     none; null until the discussion of the comment is known
     * @param root whether the comment started its discussion
     * @param side LEFT or RIGHT
     */
    record Reply(
            @Nullable String threadId,
            @Nullable Boolean resolved,
            @Nullable Boolean outdated,
            long id,
            Instant at,
            String body,
            @Nullable String url,
            Account author,
            boolean root,
            @Nullable String path,
            @Nullable String side,
            @Nullable String startSide,
            @Nullable String sha,
            @Nullable Integer line,
            @Nullable Integer startLine,
            @Nullable String originalSha,
            @Nullable Integer originalLine,
            @Nullable Integer originalStartLine) {}
}
