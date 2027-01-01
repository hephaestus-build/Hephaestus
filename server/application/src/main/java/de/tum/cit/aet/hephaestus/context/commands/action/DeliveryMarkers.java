package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Reads Hephaestus's delivery markers at a provider (ADR 0151 decision 4). It takes no lease and no epoch and writes
 * nothing, so the restore barrier can call it while egress is held. Each provider integration implements it for its
 * targets.
 */
public interface DeliveryMarkers {

    /** Whether this reader reads targets of {@code kind}. Several providers read markers, each for its own kind. */
    boolean reads(Class<? extends MarkerTarget> kind);

    /**
     * The one reader of {@code kind}, or empty when no provider reads it.
     *
     * @throws IllegalStateException when two readers claim the kind, so the choice is never silent
     */
    static Optional<DeliveryMarkers> readerOf(Class<? extends MarkerTarget> kind, List<DeliveryMarkers> readers) {
        var claiming = readers.stream().filter(reader -> reader.reads(kind)).toList();
        if (claiming.size() > 1)
            throw new IllegalStateException(claiming.size() + " delivery marker readers claim " + kind.getSimpleName());
        return claiming.stream().findFirst();
    }

    /** Finds the one native write whose marker carries {@code deliveryKey}. */
    Lookup find(long workspaceId, MarkerTarget target, String deliveryKey);

    /** Reads every Hephaestus marker on the target, for the work-copy generation floor and Slack coverage. */
    Read read(long workspaceId, MarkerTarget target);

    sealed interface MarkerTarget permits WorkItem, SlackConversation {}

    /**
     * An issue, pull request or merge request: its issue comments, review comments and reviews, or its notes and discussions.
     *
     * @param providerTarget {@code github:<repository id>#<number>}, {@code gitlab:<project id>!<iid>} for a merge
     *     request, or {@code gitlab:<project id>#<iid>} for an issue
     * @param serverUrl the address of the provider instance that owns the work
     * @param path the path of the repository there now
     */
    record WorkItem(long connectionId, String providerTarget, String serverUrl, String path) implements MarkerTarget {}

    /** A Slack DM or channel thread, read from {@code oldestTs} up to {@code latestTs} (open when null), all pages. */
    record SlackConversation(
            String team,
            String channel,
            @Nullable String threadTs,
            String oldestTs,
            @Nullable String latestTs) implements MarkerTarget {}

    sealed interface Lookup permits Found, Absent, Unknown {}

    /** @param parts the parts found, so the caller can tell whether its operation's set is complete */
    record Found(String nativeRef, List<String> parts) implements Lookup {}

    /** Only after a complete read. */
    record Absent() implements Lookup {}

    /** A refusal, a timeout, an incomplete page, no binding, or two writes with one key. It proves nothing. */
    record Unknown(String reason) implements Lookup {}

    sealed interface Read permits Complete, Incomplete {}

    record Complete(List<Marker> markers) implements Read {}

    record Incomplete(String reason) implements Read {}

    enum NoteForm {
        LINE,
        FILE
    }

    /**
     * One parsed marker.
     *
     * @param lane the copy lane, only for a copy on the work
     * @param gen the work-copy generation, or a Slack card's update generation
     * @param kind the Slack payload kind, only for Slack
     * @param covers the {@code ts} of the covered Slack messages, empty when the post covers none
     * @param draft a GitLab draft note or a pending GitHub review: it counts for the generation floor, never as found
     * @param threadRef the GitHub review thread or GitLab discussion that holds an anchored part; null elsewhere
     * @param noteForm the published form of a line or file part; null when it does not apply
     */
    record Marker(
            String key,
            String nativeRef,
            @Nullable String threadRef,
            @Nullable String lane,
            @Nullable Integer gen,
            @Nullable String part,
            @Nullable String kind,
            List<String> covers,
            boolean draft,
            @Nullable NoteForm noteForm) {
        public Marker(
                String key,
                String nativeRef,
                @Nullable String threadRef,
                @Nullable String lane,
                @Nullable Integer gen,
                @Nullable String part,
                @Nullable String kind,
                List<String> covers,
                boolean draft) {
            this(key, nativeRef, threadRef, lane, gen, part, kind, covers, draft, null);
        }
    }
}
