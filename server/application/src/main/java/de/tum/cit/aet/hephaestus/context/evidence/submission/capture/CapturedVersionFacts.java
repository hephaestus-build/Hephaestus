package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Which boards a workspace holds, who sent each version and whether each version is available. The database function
 * {@code captured_version_facts} answers without one bound owner, and it never returns a title or content.
 */
@Component
@RequiredArgsConstructor
public class CapturedVersionFacts {
    private final CapturedVersionRepository versions;
    private final ItemIndexService items;

    public Optional<Long> boardId(ItemRef item) {
        if (!item.kind().isCapturedWork()) return Optional.empty();
        return items.submissionId(item.workspaceId(), item.itemId());
    }

    /** The row lock on each version that the read finds; a lock lasts until the caller's transaction ends. */
    public enum Lock {
        NONE,
        SHARE,
        UPDATE
    }

    public record Fact(long workId, String kind, long accountId, UUID versionId, int sequence, boolean available) {}

    public List<Fact> ofWorks(long workspaceId, Collection<Long> workIds) {
        return workIds.isEmpty() ? List.of() : versions.factsOfWorks(workspaceId, workIds.toArray(Long[]::new));
    }

    public List<Fact> ofVersions(long workspaceId, Collection<UUID> versionIds, Lock lock) {
        return versionIds.isEmpty()
                ? List.of()
                : versions.factsOfVersions(workspaceId, versionIds.toArray(UUID[]::new), lock.name());
    }

    /** Locks every captured version of the workspace for update, in id order. */
    public void lockWorkspace(long workspaceId) {
        versions.lockWorkspace(workspaceId);
    }
}
