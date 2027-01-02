package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseAccess {
    private final CasePeople people;
    private final CaseSource source;
    private final CaseRepositoryAccess repositories;
    private final ProductItemQuery items;
    private final StandingWorkspaceAccess admins;
    private final SubmittedVersions versions;
    private final Clock clock;

    record Dependencies(
            long practiceId,
            String kind,
            @Nullable Long connection,
            List<PersonIdentity> roles,
            Set<PersonIdentity> partWriters,
            List<PersonCopyIdentity> identities,
            List<PersonCopyIdentity> writers,
            List<Long> repositories,
            Set<DiscussionEntries.Entry> discussion,
            Set<Long> sourceRepositories,
            List<String> limitations) {
        Dependencies {
            if (practiceId <= 0) throw new IllegalArgumentException("A saved case needs its practice");
            Objects.requireNonNull(kind);
            roles = List.copyOf(roles);
            partWriters = Set.copyOf(partWriters);
            identities = List.copyOf(identities);
            writers = List.copyOf(writers);
            repositories = List.copyOf(repositories);
            discussion = Set.copyOf(discussion);
            sourceRepositories = Set.copyOf(sourceRepositories);
            limitations = List.copyOf(limitations);
        }
    }

    record SavedCase(
            UUID id,
            long workspace,
            long account,
            long item,
            String version,
            Instant capturedAt,
            Instant expiresAt,
            Dependencies dependencies) {}

    enum Access {
        AVAILABLE,
        PAUSED,
        DISCUSSION_CHANGED,
        ENDED
    }

    /** Access is current. The item itself can have moved on since capture. */
    Access check(SavedCase savedCase, boolean hold) {
        long ws = savedCase.workspace();
        long owner = savedCase.account();
        var now = clock.instant();
        var deps = savedCase.dependencies();
        if (!savedCase.expiresAt().isAfter(now) || !admins.mayAdminister(ws, owner) || people.anyRefuses(deps))
            return Access.ENDED;
        var item = items.find(ws, savedCase.item()).orElse(null);
        if (item == null || !deps.kind().equals(item.kind().value())) return Access.ENDED;
        if ((item.kind().isDocument() || item.kind().isRepositoryWork())
                && (item.connectionId() == null || !item.connectionId().equals(deps.connection()))) return Access.ENDED;
        var state = source.check(item, deps);
        if (state != Access.AVAILABLE) return state;
        if (item.kind().isRepositoryWork()
                && !repositories.confirms(item, owner, deps.sourceRepositories(), deps.discussion())) {
            if (hold)
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CASE_REPOSITORY_UNCONFIRMED);
            return Access.PAUSED;
        }
        ItemVersion version = null;
        if (item.kind().isCapturedWork()) {
            var ref = SubmittedVersions.Ref.of(
                    items.submissionId(ws, item.itemId()).orElse(null), savedCase.version());
            if (ref == null) return Access.ENDED;
            var held = hold
                    ? versions.hold(ws, ref)
                    : versions.states(ws, List.of(ref)).get(ref);
            if (held != SubmittedVersions.State.AVAILABLE) return Access.ENDED;
            version = new ItemVersion(savedCase.version(), null);
        }
        try {
            var current = items.pin(item, version);
            if (!Objects.equals(connection(current), deps.connection())
                    || !items.refusingWriters(current).isEmpty()) return Access.ENDED;
            return hold && !current.version().value().equals(savedCase.version()) ? Access.PAUSED : Access.AVAILABLE;
        } catch (ItemCaptureException failure) {
            return switch (failure.code()) {
                case ITEM_REMOVED, ITEM_NOT_VISIBLE, CONSENT_WITHHELD -> Access.ENDED;
                default -> Access.PAUSED;
            };
        }
    }

    static @Nullable Long connection(ItemSnapshot pinned) {
        var connection = pinned.integration();
        return connection == null ? null : connection.connectionId();
    }
}
