package de.tum.cit.aet.hephaestus.mentor.handler.composition;

import de.tum.cit.aet.hephaestus.mentor.feedback.PinnedInlineAnchors;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PinnedInlineAnchorQuery {
    /** The change file in the retained composition inputs pins where a line note may sit. */
    private static final String CHANGE_PATH = "context/change.json";

    private final ReviewCompositionBasisRepository bases;
    private final ObjectMapper mapper;

    public @Nullable PinnedInlineAnchors placement(ReviewJob job) {
        var retained = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                .orElse(null);
        if (retained == null) return null;
        var change = retained.getPayload().path("files").path(CHANGE_PATH);
        if (!change.isString()) return null;
        try {
            return new PinnedInlineAnchors(mapper.readTree(Base64.getDecoder().decode(change.asString())));
        } catch (RuntimeException invalid) {
            return null;
        }
    }
}
