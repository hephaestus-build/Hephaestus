package de.tum.cit.aet.hephaestus.mentor.handler.composition;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import java.util.Base64;
import java.util.UUID;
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
        return placement(job.getWorkspaceId(), job.getId());
    }

    /** The placement that the change file of the job's retained composition basis pins. */
    public @Nullable PinnedInlineAnchors placement(long workspaceId, UUID jobId) {
        var retained = bases.findByWorkspaceIdAndJobId(workspaceId, jobId).orElse(null);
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
