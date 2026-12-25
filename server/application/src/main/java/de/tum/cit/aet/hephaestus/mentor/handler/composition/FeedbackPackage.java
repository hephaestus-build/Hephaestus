package de.tum.cit.aet.hephaestus.mentor.handler.composition;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/** A draft from admitted results; the caller's fenced attempt supplies its owner and review. */
public record FeedbackPackage(
        List<UUID> basisResultIds,
        List<ComposedFeedback> composition,
        boolean publicComposition,
        @Nullable String publicationContext,
        @Nullable UUID editOf,
        @JsonIgnore @Nullable PrivateSources sources) {
    public FeedbackPackage(
            List<UUID> basisResultIds,
            List<ComposedFeedback> composition,
            boolean publicComposition,
            @Nullable String publicationContext,
            @Nullable UUID editOf) {
        this(basisResultIds, composition, publicComposition, publicationContext, editOf, null);
    }

    /** Only the server attaches its own record, after reading the checked proposal back. */
    public FeedbackPackage withSources(@Nullable PrivateSources read) {
        if (publicComposition) throw new IllegalArgumentException("Only a private call has private sources.");
        return new FeedbackPackage(basisResultIds, composition, false, publicationContext, editOf, read);
    }

    private static final JsonMapper MAPPER = new JsonMapper();

    public FeedbackPackage(
            List<UUID> basisResultIds,
            List<ComposedFeedback> composition,
            boolean publicComposition,
            @Nullable String publicationContext) {
        this(basisResultIds, composition, publicComposition, publicationContext, null);
    }

    public FeedbackPackage {
        basisResultIds = List.copyOf(basisResultIds);
        composition = List.copyOf(composition);
    }

    /** Identifies these exact checked words and support in this sealed review, across attempt restarts. */
    public String draftId(UUID reviewId) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(reviewId.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest(MAPPER.writeValueAsBytes(this)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
