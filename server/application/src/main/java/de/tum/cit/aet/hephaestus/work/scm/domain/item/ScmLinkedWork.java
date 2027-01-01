package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.api.WorkRelations;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource.Preview;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ScmLinkedWork implements WorkRelations {
    private final ScmItemRows items;
    private final ScmItemAccess access;
    private final StoredWorkReader stored;
    private final ScmItemReferences references;

    public record Resolved(long itemId, boolean hasLinkedWork) {}

    /** Activity supplies the mirror id and the origin it displayed. Neither one alone identifies an import. */
    public Map<Long, Resolved> resolve(long workspaceId, long readerAccountId, Map<Long, ProviderReference> work) {
        var result = new HashMap<Long, Resolved>();
        read(workspaceId, readerAccountId, work, 1)
                .forEach((source, links) -> result.put(
                        source, new Resolved(links.itemId(), !links.peers().isEmpty())));
        return Map.copyOf(result);
    }

    @Override
    public List<WorkRelationDTO> related(
            ItemRef root, long accountId, Visible reference, @Nullable String revision, int limit) {
        var source = access.selectedRow(root).orElse(null);
        if (source == null
                || !(root.kind().isIssue() || root.kind().isChange()))
            return List.of();
        var links = read(root.workspaceId(), accountId, Map.of(source, reference), limit)
                .get(source);
        if (links == null || links.itemId() != root.itemId() || !Objects.equals(revision, links.revision()))
            return List.of();
        return List.copyOf(links.peers());
    }

    private record Links(long itemId, @Nullable String revision, List<WorkRelationDTO> peers) {}

    private Map<Long, Links> read(long workspaceId, long reader, Map<Long, ProviderReference> work, int limit) {
        if (work.isEmpty()) return Map.of();
        var rows = closingLinks(workspaceId, List.copyOf(work.keySet()));
        var ids = new LinkedHashSet<Long>();
        for (var row : rows) {
            ids.add(row.itemId());
            if (row.peerId() != null) ids.add(row.peerId());
        }
        var visible = references.readIds(workspaceId, reader, List.copyOf(ids), true);
        var result = new HashMap<Long, Links>();
        for (var row : rows) {
            var root = visible.get(row.itemId());
            if (root == null || !(root.reference() instanceof Visible item) || !matches(work.get(row.sourceId()), item))
                continue;
            var links = result.computeIfAbsent(
                    row.sourceId(), ignored -> new Links(row.itemId(), root.revision(), new ArrayList<>()));
            Long peerId = row.peerId();
            if (peerId == null || links.peers().size() >= limit) continue;
            Preview peer = visible.get(peerId);
            if (peer == null
                    || !(peer.reference() instanceof Visible target)
                    || !"AVAILABLE".equals(target.availability())
                    || !target.origin().equals(item.origin())) continue;
            var kind = (item.kind().equals(ScmItemEvents.PULL_REQUEST.value()) || item.kind().equals(ScmItemEvents.MERGE_REQUEST.value()))
                    ? WorkRelationKind.CLOSES
                    : WorkRelationKind.CLOSED_BY;
            links.peers()
                    .add(new WorkRelationDTO(
                            kind,
                            new AdmittedWorkItemDTO(
                                    peerId.toString(),
                                    target.kind(),
                                    target,
                                    peer.lastActivityAt(),
                                    peer.lastActivityKind())));
        }
        return result;
    }

    private record ClosingLink(
            long itemId, long sourceId, @Nullable Long peerId) {}

    /** A stored link names two rows of the tool. Each must still have a live item of its own. */
    private List<ClosingLink> closingLinks(long workspaceId, List<Long> sourceIds) {
        var closings = stored.closings(sourceIds);
        var sources = Stream.concat(
                        sourceIds.stream(),
                        closings.stream().flatMap(link -> Stream.of(link.changeId(), link.issueId())))
                .distinct()
                .toList();
        var bySource = items.ofWork(workspaceId, sources).stream()
                .filter(item -> item.getTool() != null)
                .collect(Collectors.groupingBy(ScmItemQueryRepository.Node::getRowId));
        var links = new ArrayList<ClosingLink>();
        for (long source : sourceIds) {
            for (var root : bySource.getOrDefault(source, List.of())) {
                var peers = closings.stream()
                        .filter(link -> link.changeId() == source || link.issueId() == source)
                        .map(link -> link.changeId() == source ? link.issueId() : link.changeId())
                        .flatMap(peer -> bySource.getOrDefault(peer, List.of()).stream())
                        .filter(peer -> Objects.equals(peer.getTool(), root.getTool()))
                        .map(ScmItemQueryRepository.Node::getId)
                        .sorted(Comparator.reverseOrder())
                        .toList();
                if (peers.isEmpty()) links.add(new ClosingLink(root.getId(), source, null));
                for (long peer : peers) links.add(new ClosingLink(root.getId(), source, peer));
            }
        }
        return links;
    }

    private static boolean matches(@Nullable ProviderReference expected, Visible current) {
        return expected instanceof Visible visible
                && "AVAILABLE".equals(visible.availability())
                && "AVAILABLE".equals(current.availability())
                && visible.kind().equals(current.kind())
                && visible.id().equals(current.id())
                && visible.origin().equals(current.origin());
    }
}
