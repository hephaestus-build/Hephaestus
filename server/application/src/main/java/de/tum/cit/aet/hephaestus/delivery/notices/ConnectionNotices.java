package de.tum.cit.aet.hephaestus.delivery.notices;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemQuery.AnnouncedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemQuery.Report;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** An event can arrive late or twice. Only the current state under the connection locks decides what stays open. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ConnectionNotices {
    private final ConnectionProblemQuery problems;
    private final NoticeRepository notices;
    private final OwnerScope owners;
    private final Clock clock;
    private final ActiveWorkspaceIds workspaces;

    @Transactional
    public void refresh(long workspaceId) {
        if (!workspaces.isActiveTeam(workspaceId)) return;
        problems.holdAnnounced(workspaceId).ifPresent(current -> reconcile(workspaceId, current));
    }

    private void reconcile(long workspaceId, List<AnnouncedConnection> current) {
        owners.ofWorkspaceJob(workspaceId);
        var now = clock.instant();
        var existing = new HashMap<Notice.Key, Notice>();
        var removed = new HashSet<Long>();
        for (var notice : notices.hold(workspaceId)) {
            if (current.stream().noneMatch(source -> notice.connectionId() == source.connectionId())) {
                // A disconnect removes the record, even if the same tool has a new connection.
                removed.add(notice.connectionId());
            } else {
                existing.put(notice.key(), notice);
            }
        }
        for (long id : removed) notices.forget(workspaceId, id);

        // Listeners share the source locks. Insert missing keys in the same order on every server.
        var seen = new HashSet<Notice.Key>();
        for (var source : current) {
            for (var report : source.reports().stream()
                    .sorted(Comparator.comparing(Report::type))
                    .toList()) {
                var key = new Notice.Key(workspaceId, source.kind(), report.type());
                if (!seen.add(key)) continue;
                var since = Objects.requireNonNullElse(report.since(), now);
                var notice = existing.remove(key);
                if (notice == null) {
                    notices.open(
                            workspaceId,
                            source.kind().name(),
                            report.type().name(),
                            report.action().name(),
                            source.connectionId(),
                            report.revision(),
                            since);
                } else {
                    notice.report(source.connectionId(), report.revision(), report.action(), since);
                }
            }
        }
        existing.values().forEach(notice -> notice.recover(now));
    }
}
