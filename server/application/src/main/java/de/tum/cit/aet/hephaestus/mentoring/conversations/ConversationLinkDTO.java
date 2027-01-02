package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * What one of Hephaestus's link tools showed in a message: a practice result, one of its problems, or prepared feedback,
 * with Hephaestus's words about it. A link to a result or problem is discussion; only shown prepared feedback is delivery.
 *
 * <p>Each read checks the cited row again for the reader. A link whose row is gone, or that the reader can no longer read,
 * is unavailable and carries only its kind and id: no words, practice or item that would tell what it was.
 */
@Schema(description = "A practice result, problem or prepared feedback Hephaestus showed in a message")
public record ConversationLinkDTO(
        @NonNull Kind kind,

        @Schema(description = "The result, problem or feedback id, by kind") @NonNull
        UUID id,

        @Schema(
                description =
                        "Whether the developer can still read it; false when it is gone or no longer theirs to read",
                requiredMode = RequiredMode.REQUIRED)
        boolean available,

        @Schema(description = "Hephaestus's words about it, shown to the developer; only when available") @Nullable
        String text,

        @Schema(
                description = "The practice it is about: a problem's through its result, feedback's when it is about"
                        + " one practice; only when available")
        @Nullable
        String practiceSlug,

        @Schema(
                description = "The item (pull request, issue, conversation or document) it is about: a problem's"
                        + " through its result; only when available and while the developer can open it")
        @Nullable
        Long itemId,

        @Schema(description = "The name of that item in its tool; absent when itemId is absent")
        ProviderReference.@Nullable Visible itemReference,

        @Schema(
                description = "Whether it is about an item that the developer cannot open now, so itemId is absent",
                requiredMode = RequiredMode.REQUIRED)
        boolean itemUnavailable) {

    /** A link whose row the developer can read: Hephaestus's words, and the practice and item when it names them. */
    static ConversationLinkDTO available(
            Kind kind, UUID id, String text, @Nullable String practiceSlug, @Nullable Long itemId) {
        return new ConversationLinkDTO(kind, id, true, text, practiceSlug, itemId, null, false);
    }

    /** A link whose row is gone or that the developer can no longer read: its kind and id only. */
    static ConversationLinkDTO unavailable(Kind kind, UUID id) {
        return new ConversationLinkDTO(kind, id, false, null, null, null, null, false);
    }

    /** Which link tool showed it: {@code link_result}, {@code link_problem} or {@code show_feedback}. */
    public enum Kind {
        CHECK,
        PROBLEM,
        FEEDBACK,
    }
}
