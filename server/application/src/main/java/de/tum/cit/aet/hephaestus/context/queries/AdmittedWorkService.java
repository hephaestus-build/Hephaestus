package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemActions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Batch;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChecks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDetailReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDetailReader.Detail;
import de.tum.cit.aet.hephaestus.context.queries.WorkAdmission.Admitted;
import de.tum.cit.aet.hephaestus.context.queries.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.context.queries.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class AdmittedWorkService implements OpenWork {
    private static final int MAX_SIZE = 50;
    private static final int MAX_RELATIONS = 10;
    private final WorkDirectoryIndex index;
    private final WorkAdmission admission;
    private final IntegrationManifestRegistry manifests;
    private final List<WorkRelations> links;
    private final ActivityOutcomes outcomes;
    private final List<WorkDetailReader> details;
    private final List<WorkChecks> checks;
    private final List<ItemActions> actions;
    private final SystemSecrets secrets;
    private final Clock clock;

    /**
     * Work of one tool or one kind, newest additions first. Each batch is admitted by its tool, so the list has no
     * count.
     *
     * @param tool the stored code of a tool, or null for every tool
     */
    public CursorPageDTO<AdmittedWorkItemDTO> list(
            long workspaceId,
            PersonAct act,
            @Nullable String tool,
            @Nullable String kind,
            @Nullable String cursor,
            int size) {
        if (size < 1 || size > MAX_SIZE) throw new InvalidInputException("Choose a page size from 1 to 50.");
        long accountId = act.requireSelf();
        long before = cursor == null ? Long.MAX_VALUE : position(workspaceId, accountId, cursor);
        var visible = collect(
                workspaceId, accountId, before, size + 1, tool, key -> index.page(workspaceId, act, key, tool, kind));
        var current = recheck(workspaceId, act, visible, List.of());
        visible.removeIf(row -> !current.containsKey(row.ref().itemId()));
        var page =
                visible.stream().limit(size).map(root -> root.item().linked()).toList();
        return new CursorPageDTO<>(
                page,
                visible.size() > size
                        ? cursor(workspaceId, accountId, page.getLast().id())
                        : null);
    }

    /**
     * Items that another read found, as the reader may see them now. An item that they may not open is absent. One call
     * asks each tool once, so pass all items of an answer together.
     */
    public Map<Long, AdmittedWorkItemDTO> shown(long workspaceId, PersonAct act, Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        var candidates =
                List.copyOf(index.current(workspaceId, act, List.copyOf(ids)).values());
        return admission.admit(workspaceId, act.requireSelf(), candidates).stream()
                .collect(Collectors.toMap(
                        root -> root.ref().itemId(), root -> root.item().linked()));
    }

    /** The admitted item that a tool adds its own content to. */
    public record Opening(
            ItemRef item,
            long accountId,
            ProviderReference.Visible reference,
            @Nullable String revision) {}

    public record Opened<T>(WorkItemPageDTO work, T content) {}

    /**
     * Opens one item of one tool. The item, its links and their access are checked again after {@code content} has read
     * from the tool. {@code content} still decides what this reader may see inside the item. An item of another tool or
     * kind answers like an unreadable one, before {@code content} runs.
     */
    public <T> Opened<T> open(
            long workspaceId,
            PersonAct act,
            String itemId,
            IntegrationKind tool,
            ItemKind kind,
            Function<Opening, Optional<T>> content) {
        return open(
                workspaceId,
                act,
                itemId,
                item -> item.kind().equals(kind.value())
                        && item.reference().origin().provider().equals(tool.name()),
                content);
    }

    private record Contribution(
            @Nullable WorkDiscussionDTO discussion,
            @Nullable Detail detail) {}

    public CursorPageDTO<SourceOccurrenceDTO> history(long workspaceId, PersonAct act, String itemId, String cursor) {
        var page = Page.from(cursor).orElseThrow(() -> new InvalidInputException("Choose a valid history position."));
        var opened = open(workspaceId, act, itemId, _ -> true, root -> {
            var found = details.stream()
                    .flatMap(reader ->
                            reader
                                    .history(root.item(), root.accountId(), root.reference(), root.revision(), page)
                                    .stream())
                    .limit(2)
                    .toList();
            return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.<WorkDetailReader.HistoryPage>empty();
        });
        var history = opened.content();
        return new CursorPageDTO<>(history.events(), history.earlier() ? page.nextCursor() : null);
    }

    public AdmittedWorkDetailDTO detail(long workspaceId, PersonAct act, String itemId) {
        var opened = open(workspaceId, act, itemId, _ -> true, root -> {
            var found = details.stream()
                    .flatMap(reader ->
                            reader.detail(root.item(), root.accountId(), root.reference(), root.revision()).stream())
                    .limit(2)
                    .toList();
            return Optional.of(new Contribution(
                    discussion(root.item(), root.accountId()),
                    found.size() == 1 ? found.getFirst().preview() : null));
        });
        var work = opened.work();
        var detail = opened.content().detail();
        return new AdmittedWorkDetailDTO(
                work.item(),
                work.revision(),
                work.asOf(),
                work.relations(),
                work.outcome(),
                opened.content().discussion(),
                detail == null ? null : detail.github(),
                detail == null ? null : detail.gitlab(),
                detail == null ? null : detail.figma(),
                detail == null ? List.of() : detail.history(),
                (detail != null && detail.earlier()) ? true : null,
                work.checks(),
                work.actions());
    }

    private <T> Opened<T> open(
            long workspaceId,
            PersonAct act,
            String itemId,
            Predicate<AdmittedWorkItemDTO> expected,
            Function<Opening, Optional<T>> read) {
        if (!itemId.matches("[1-9][0-9]{0,18}")) throw unavailable();
        long id;
        try {
            id = Long.parseLong(itemId);
        } catch (NumberFormatException ignored) {
            throw unavailable();
        }
        var root = one(workspaceId, act, id)
                .filter(admitted -> expected.test(admitted.item()))
                .orElseThrow(AdmittedWorkService::unavailable);
        var roots = new ArrayList<Admitted>();
        roots.add(root);
        var relations = new ArrayList<WorkRelationDTO>();
        var connection = root.ref().connectionId();
        if (connection != null) {
            var parent = root.parentId();
            if (parent != null)
                one(workspaceId, act, parent)
                        .filter(other -> sameOrigin(root, other))
                        .ifPresent(other -> {
                            roots.add(other);
                            relations.add(new WorkRelationDTO(WorkRelationKind.PARENT, other.item()));
                        });
            for (var source : links) {
                if (relations.size() == MAX_RELATIONS) break;
                relations.addAll(source.related(
                        root.ref(),
                        act.requireSelf(),
                        root.item().reference(),
                        root.revision(),
                        MAX_RELATIONS - relations.size()));
            }
            if (relations.size() < MAX_RELATIONS) {
                var children = collect(
                        workspaceId,
                        act.requireSelf(),
                        Long.MAX_VALUE,
                        MAX_RELATIONS - relations.size(),
                        null,
                        key -> index.children(workspaceId, act, id, key));
                for (var child : children) {
                    if (sameOrigin(root, child) && Objects.equals(child.parentId(), id)) {
                        roots.add(child);
                        relations.add(new WorkRelationDTO(WorkRelationKind.CHILD, child.item()));
                    }
                }
            }
        }
        var content = read.apply(
                        new Opening(root.ref(), act.requireSelf(), root.item().reference(), root.revision()))
                .orElseThrow(AdmittedWorkService::unavailable);
        var review = checks.size() == 1
                ? checks.getFirst().forItem(workspaceId, act.requireSelf(), id).orElse(null)
                : null;
        var outcome = checks.isEmpty()
                ? outcomes.forReader(workspaceId, act.requireSelf(), List.of(id))
                        .get(id)
                : review == null ? null : review.outcome();
        var admittedResults = review != null
                        && !review.checks().isEmpty()
                        && review.checks().stream()
                                .map(WorkCheckDTO::checkId)
                                .toList()
                                .equals(review.outcome().checkIds())
                ? review.checks()
                : null;
        // An empty list would say that nothing can be done, and nobody here knows that without an owner.
        var possible = actions.isEmpty()
                ? null
                : actions.stream()
                        .flatMap(owner -> owner.forReader(workspaceId, act.requireSelf(), id).stream())
                        .map(WorkActionDTO::from)
                        .toList();
        var current = recheck(
                workspaceId,
                act,
                roots,
                relations.stream().map(WorkRelationDTO::item).toList());
        if (!current.containsKey(id)) throw unavailable();
        relations.removeIf(
                relation -> !current.containsKey(Long.valueOf(relation.item().id())));
        return new Opened<>(
                new WorkItemPageDTO(
                        root.item().linked(),
                        root.revision(),
                        clock.instant(),
                        relations.stream()
                                .map(link -> new WorkRelationDTO(
                                        link.kind(), link.item().linked()))
                                .toList(),
                        outcome,
                        admittedResults,
                        possible),
                content);
    }

    private @Nullable WorkDiscussionDTO discussion(ItemRef item, long accountId) {
        String tool = item.sourceTool();
        if (tool == null || item.connectionId() == null) return null;
        var manifest = manifests.manifestFor(IntegrationKind.fromName(tool)).orElse(null);
        if (!(manifest instanceof SourceOperationManifest source)
                || !(source.reader(item.kind()).orElse(null) instanceof ThreadDiscussion reader)
                || !reader.supports(item)) return null;
        return reader.current(item.workspaceId(), accountId, item)
                .filter(value -> !value.messages().isEmpty())
                .map(WorkDiscussionDTO::from)
                .orElse(null);
    }

    private static boolean sameOrigin(Admitted root, Admitted other) {
        return root.item().reference().origin().equals(other.item().reference().origin());
    }

    @Override
    public boolean opens(long workspaceId, PersonAct act, long itemId) {
        try {
            return one(workspaceId, act, itemId)
                    .filter(root ->
                            recheck(workspaceId, act, List.of(root), List.of()).containsKey(itemId))
                    .isPresent();
        } catch (CaptureRefusedException notAMember) {
            return false;
        }
    }

    private Optional<Admitted> one(long workspaceId, PersonAct act, long id) {
        return index.item(workspaceId, act, id)
                .flatMap(row -> admission.admit(workspaceId, act.requireSelf(), List.of(row)).stream()
                        .findFirst());
    }

    private static EntityNotFoundException unavailable() {
        return new EntityNotFoundException("This work is unavailable.");
    }

    // Only an admitted row can fill a page, prove another page exists or supply a cursor.
    private List<Admitted> collect(
            long workspaceId,
            long accountId,
            long before,
            int limit,
            @Nullable String tool,
            LongFunction<List<Candidate>> fetch) {
        long cursor = before;
        var result = new ArrayList<Admitted>();
        while (result.size() < limit) {
            var rows = fetch.apply(cursor);
            if (rows.isEmpty()) break;
            for (var admitted : admission.admit(workspaceId, accountId, rows)) {
                // A submission stores no tool: its kind names it, and only the admitted row carries that name.
                if (tool != null
                        && !admitted.item().reference().origin().provider().equals(tool)) continue;
                result.add(admitted);
                if (result.size() == limit) break;
            }
            if (rows.size() < WorkDirectoryIndex.BATCH) break;
            cursor = rows.getLast().id();
        }
        return result;
    }

    /** Recheck the page, its lookahead and both ends of each link after all provider I/O. */
    public Map<Long, Candidate> recheck(
            long workspaceId, PersonAct act, List<Admitted> roots, List<AdmittedWorkItemDTO> peers) {
        var ids = new LinkedHashSet<Long>();
        var proofs = new LinkedHashSet<Batch>();
        for (var root : roots) {
            ids.add(root.ref().itemId());
            if (root.proof() != null) proofs.add(root.proof());
        }
        for (var peer : peers) ids.add(Long.valueOf(peer.id()));
        var current = new HashMap<>(index.current(workspaceId, act, List.copyOf(ids)));
        var checked = new HashMap<Long, Admitted>();
        var rows = ids.stream().map(current::get).filter(Objects::nonNull).toList();
        for (var row : admission.recheck(workspaceId, act.requireSelf(), rows, proofs)) {
            checked.put(row.ref().itemId(), row);
        }
        for (var root : roots) {
            long id = root.ref().itemId();
            if (!root.matches(checked.get(id))) current.remove(id);
        }
        for (var peer : peers) {
            long id = Long.parseLong(peer.id());
            var row = checked.get(id);
            if (row == null || !peer.equals(row.item())) current.remove(id);
        }
        return current;
    }

    private String cursor(long workspaceId, long accountId, String id) {
        return id + "." + secrets.mac("work-items", workspaceId + ":" + accountId + ":" + id);
    }

    private long position(long workspaceId, long accountId, String cursor) {
        if (cursor.matches("[1-9][0-9]{0,18}[.][0-9a-f]{64}")) {
            String id = cursor.substring(0, cursor.indexOf('.'));
            if (MessageDigest.isEqual(
                    cursor.getBytes(StandardCharsets.US_ASCII),
                    cursor(workspaceId, accountId, id).getBytes(StandardCharsets.US_ASCII))) return Long.parseLong(id);
        }
        throw new InvalidInputException("Reload the work list and try again.");
    }
}
