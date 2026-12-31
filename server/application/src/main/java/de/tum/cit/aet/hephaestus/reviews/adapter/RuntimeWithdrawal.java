package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeControls;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultErasureCause;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.ArtifactsRetiring;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RuntimeWithdrawal {
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final ConversationContextLocks context;
    private final PracticesPrivacyRepository rows;
    private final DerivedResultEraser results;
    private final Optional<RuntimeControls> controls;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void retire(ArtifactsRetiring retiring) {
        long ws = retiring.workspaceId();
        var links = new HashSet<>(retiring.links());
        if (links.isEmpty()) return;
        boolean withdrawn = retiring.reason() == ArtifactsRetiring.Reason.WITHDRAWN;
        boolean expired = retiring.reason() == ArtifactsRetiring.Reason.EXPIRED;
        if (withdrawn) context.exclude(List.of(ws));
        // PostgreSQL compares UUIDs as unsigned bytes. Even an unattached capture can race its first start.
        var locked = new ArrayList<Review>();
        links.stream()
                .map(ArtifactsRetiring.Link::reviewId)
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .forEach(id -> reviews.lockByIdAndWorkspaceId(id, ws).ifPresent(locked::add));
        var matched = new ArrayList<UUID>();
        var derived = new ArrayList<UUID>();
        for (var review : locked) {
            var manifest = review.getRuntimeManifestId();
            if (manifest == null) {
                if (withdrawn
                        && review.getRuntimePin() == null
                        && review.getStatus().isTerminal()) {
                    for (var link : links) {
                        if (link.historical() && link.reviewId().equals(review.getId())) {
                            derived.addAll(rows.historicalResults(ws, review.getId(), link.manifestId()));
                            if (review.getKind() == ReviewKind.TRIAL) review.setReport(null);
                        }
                    }
                }
                continue;
            }
            if (!links.contains(new ArtifactsRetiring.Link(review.getId(), manifest))) continue;
            if (expired && review.getRuntimePin() == null) continue;
            matched.add(review.getId());
            if (!review.getStatus().isTerminal()) termination.cancel(ws, review.getId());
            review.setRuntimePin(null);
            controls.ifPresent(c -> c.request(review, true));
            if (!expired) review.setRuntimeManifestId(null);
            if (review.getKind() == ReviewKind.TRIAL) review.setReport(null);
        }
        if (withdrawn && !matched.isEmpty()) derived.addAll(rows.runtimeResults(ws, matched));
        if (!derived.isEmpty()) results.erase(ws, derived, ResultErasureCause.WITHDRAWAL);
        if (matched.isEmpty()) return;
        rows.clearRuntimeClosures(ws, matched);
        rows.deleteRuntimeEvents(ws, matched);
    }
}
