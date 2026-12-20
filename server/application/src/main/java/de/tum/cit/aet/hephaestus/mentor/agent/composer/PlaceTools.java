package de.tum.cit.aet.hephaestus.mentor.agent.composer;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The composer tools that the gateway binds to each place kind (ADR 0121 decision 6), and the name of the draft that a
 * checked call returns. A work place has the four tools that check, publish, edit and answer on the work. A channel
 * thread has none of them.
 */
final class PlaceTools {
    static final String CHECK_PACKAGE = "check_package";
    static final String PUBLISH_PACKAGE = "publish_package";
    static final String EDIT_OWN = "edit_own";
    static final String REPLY_ON_WORK = "reply_on_work";

    private PlaceTools() {}

    static List<String> of(PlaceKind kind) {
        return switch (kind) {
            case WORK_PLACE -> List.of(CHECK_PACKAGE, PUBLISH_PACKAGE, EDIT_OWN, REPLY_ON_WORK);
            case CHANNEL_THREAD -> List.of();
        };
    }

    /**
     * Why a turn on a place of {@code kind} that the prompt offered {@code offered} may not call {@code tool}; null when
     * it may. The answer names only the tools that this turn may call, so it says nothing about another kind's tools.
     */
    static @Nullable String refusal(PlaceKind kind, List<String> offered, String tool) {
        var callable = offered.stream().filter(of(kind)::contains).toList();
        if (callable.contains(tool)) return null;
        return callable.isEmpty()
                ? "There is no tool named " + tool + "; this turn has no tools."
                : "There is no tool named " + tool + "; the tools of this turn are " + String.join(", ", callable)
                        + ".";
    }

    /**
     * The name of a checked draft: a digest of the session that the check read and of the call. The same call on the
     * same session names the same draft, and any change to either names another one.
     */
    static String draftId(
            String handoffDigest,
            String publicHistory,
            @Nullable String publicationContext,
            String tool,
            String arguments) {
        String context = publicationContext == null ? "" : publicationContext;
        List<String> parts = List.of(handoffDigest, publicHistory, context, tool, arguments);
        // Each part is length-prefixed, so no two different calls join to the same bytes.
        var joined = new StringBuilder();
        for (var part : parts) joined.append(part.length()).append(':').append(part);
        return ProvenanceDigest.sha256Hex(joined.toString().getBytes(StandardCharsets.UTF_8));
    }
}
