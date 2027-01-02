package de.tum.cit.aet.hephaestus.context.sync.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRetainedOccasionEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.ReviewRefusalRecorder;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
class PendingChangeVersions {
    private final ItemIndexService writer;
    private final ScmItemQueryRepository indexed;
    private final ItemEventService events;
    private final ScmItemService items;
    private final ScmRetainedOccasionEvidence occasionEvidence;
    private final MeterRegistry meters;

    /**
     * Pins the occasions this pull request recorded before its version was known, once the mirror can prove one. The
     * fence and the version are read in this transaction under the item lock, so an equal fence means the version
     * differs from the occasion's only by the base. An occasion whose fence changed is withheld: the change is its own
     * occasion, and the old one is never pinned to later work.
     */
    void complete(List<ToolStoredRepositories.Reader> readers, long pullRequestId) {
        for (var source : readers) {
            long workspace = source.workspaceId();
            var item = indexed.work(workspace, source.connectionId(), ScmWorkItemIndex.CHANGES, pullRequestId)
                    .map(ScmItemQueryRepository.Selection::item)
                    .orElse(null);
            if (item == null || events.unresolved(workspace, item.itemId()).isEmpty()) continue;
            if (!writer.lock(workspace, item.itemId()).equals(item)) continue;
            String fence;
            ItemVersion version = null;
            try {
                fence = items.pendingFence(item).orElseThrow();
                version = items.currentVersion(item).orElseThrow();
            } catch (ItemCaptureException unavailable) {
                if (unavailable.code() == ItemCaptureCode.ITEM_REMOVED) {
                    for (var event : events.unresolved(workspace, item.itemId())) {
                        events.stop(workspace, item.itemId(), event, Stop.REMOVED);
                    }
                    continue;
                }
                if (unavailable.code() != ItemCaptureCode.VERSION_UNAVAILABLE
                        && unavailable.code() != ItemCaptureCode.SOURCE_NOT_READY
                        && unavailable.code() != ItemCaptureCode.ITEM_NOT_VISIBLE) throw unavailable;
                fence = fence(item);
                if (fence == null) continue;
            }
            for (var event : events.unresolved(workspace, item.itemId())) {
                if (!event.pendingFence().equals(fence))
                    events.stop(workspace, item.itemId(), event, Stop.VERSION_MOVED);
                else if (version != null) {
                    String completed;
                    try {
                        completed = occasionEvidence.complete(events.pendingEvidence(workspace, event.id()), version);
                    } catch (ItemCaptureException invalid) {
                        // A record of a newer schema comes from a newer server. It stays pending for a later pass,
                        // which its pending deadline bounds, and never rolls back the sync that reached it.
                        if (invalid.code() == ItemCaptureCode.CAPTURE_FAILED) {
                            log.warn(
                                    "Pending occasion evidence stays pending: workspaceId={}, itemId={}, eventId={},"
                                            + " reason={}",
                                    workspace,
                                    item.itemId(),
                                    event.id(),
                                    invalid.code());
                            continue;
                        }
                        if (invalid.code() != ItemCaptureCode.STORED_RECORD_INVALID) throw invalid;
                        // A bad retained record is local to its occasion, not a failed shared provider read. Only a
                        // repair of the record helps, so an operator is told.
                        ReviewRefusalRecorder.record(
                                meters, "submission", invalid.code().name());
                        log.error(
                                "Pending occasion evidence could not be completed: workspaceId={}, itemId={},"
                                        + " eventId={}, reason={}",
                                workspace,
                                item.itemId(),
                                event.id(),
                                invalid.code());
                        continue;
                    }
                    // The equal fence proves the retained words, head and target unchanged; only the base is new. The
                    // state and roles stay those the occasion retained, also when they changed since.
                    events.pin(workspace, item.itemId(), event, version.value(), completed);
                }
            }
        }
    }

    /** The item's pending fence, or null while the source cannot compose one (no head stored, or not visible). */
    private @Nullable String fence(ItemRef item) {
        try {
            return items.pendingFence(item).orElse(null);
        } catch (ItemCaptureException unavailable) {
            if (unavailable.code() == ItemCaptureCode.VERSION_UNAVAILABLE
                    || unavailable.code() == ItemCaptureCode.SOURCE_NOT_READY
                    || unavailable.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) return null;
            throw unavailable;
        }
    }
}
