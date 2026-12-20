package de.tum.cit.aet.hephaestus.mentor.agent.handler.composition;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PinnedInlineAnchorQuery {
    /** The change file that pins where a line note may sit, as staged evidence and a work-place handoff name it. */
    public static final String CHANGE_PATH = "context/change.json";

    private final ReviewCompositionBasisRepository bases;
    private final ObjectMapper mapper;

    public @Nullable PinnedInlineAnchors placement(ReviewJob job) {
        var retained = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                .orElse(null);
        if (retained == null) return null;
        var change = retained.getPayload().path("files").path(CHANGE_PATH);
        if (!change.isString()) return null;
        try {
            return placement(Base64.getDecoder().decode(change.asString()));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** The placement that a copied change file pins; null when the file is absent or unreadable. */
    public @Nullable PinnedInlineAnchors placement(byte @Nullable [] change) {
        if (change == null) return null;
        try {
            return new PinnedInlineAnchors(mapper.readTree(change));
        } catch (RuntimeException invalid) {
            return null;
        }
    }
}
