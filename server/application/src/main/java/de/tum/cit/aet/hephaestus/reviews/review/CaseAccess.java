package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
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
    private final ActiveConnections connections;
    private final CasePeople people;
    private final CaseSource source;
    private final CaseRepositoryAccess repositories;
    private final ProductItemQuery items;
    private final StandingWorkspaceAccess admins;
    private final SubmittedVersions versions;
    private final Clock clock;
    private final PracticeTrialProperties trials;

    record Dependencies(
            long practiceId,
            String kind,
            @Nullable Long connection,
            List<PersonIdentity> roles,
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
            identities = List.copyOf(identities);
            writers = List.copyOf(writers);
            repositories = List.copyOf(repositories);
            discussion = Set.copyOf(discussion);
            sourceRepositories = Set.copyOf(sourceRepositories);
            limitations = List.copyOf(limitations);
        }
    }

    record Capture(
            UUID id,
            long workspace,
            long account,
            long item,
            String version,
            Instant capturedAt,
            Instant expiresAt,
            String digest,
            Dependencies dependencies) {}

    enum Access {
        AVAILABLE,
        PAUSED,
        DISCUSSION_CHANGED,
        ENDED
    }

    /** Access is current. The item itself can have moved on since capture. */
    Access check(Capture capture, boolean hold) {
        long ws = capture.workspace();
        long owner = capture.account();
        var now = clock.instant();
        var deps = capture.dependencies();
        if (!capture.expiresAt().isAfter(now)
                || !capture.capturedAt().plus(trials.retention()).isAfter(now)
                || !admins.mayAdminister(ws, owner)
                || people.anyRefuses(deps)) return Access.ENDED;
        var item = items.find(ws, capture.item()).orElse(null);
        if (item == null || !deps.kind().equals(item.kind().value()) || item.sourceId() == null) return Access.ENDED;
        if (item.kind().isDocument()
                && (item.connectionId() == null || !item.connectionId().equals(deps.connection()))) return Access.ENDED;
        var state = source.check(item, item.sourceId(), deps);
        if (state != Access.AVAILABLE) return state;
        if (item.kind().isRepositoryWork() && !repositories.confirms(ws, owner, deps.sourceRepositories())) {
            if (hold)
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CASE_REPOSITORY_UNCONFIRMED);
            return Access.PAUSED;
        }
        ItemVersion version = null;
        if (item.kind().isCapturedWork()) {
            var ref = SubmittedVersions.Ref.of(item.sourceId(), capture.version());
            if (ref == null) return Access.ENDED;
            var held = hold
                    ? versions.hold(ws, ref)
                    : versions.states(ws, List.of(ref)).get(ref);
            if (held != SubmittedVersions.State.AVAILABLE) return Access.ENDED;
            version = new ItemVersion(capture.version(), null);
        } else if (items.isScanScope(item.kind())) {
            // The source authorized the repository. CaseEvidence fetches and verifies the saved tree on the worker.
            return connections
                            .findActive(ws)
                            .filter(active -> Objects.equals(active.connectionId(), deps.connection()))
                            .isPresent()
                    ? Access.AVAILABLE
                    : Access.ENDED;
        }
        try {
            var current = items.pin(item, version);
            if (!Objects.equals(connection(current), deps.connection())
                    || !items.refusingWriters(current).isEmpty()) return Access.ENDED;
            return hold && !current.version().value().equals(capture.version()) ? Access.PAUSED : Access.AVAILABLE;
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
