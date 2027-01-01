package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Batch;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Preview;
import de.tum.cit.aet.hephaestus.context.queries.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Which rows of the work directory one reader may open in their tool now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class WorkAdmission {
    private final IntegrationManifestRegistry manifests;
    private final ItemOrigins.References words;
    private final List<ItemReferenceSource> readers;

    /** @param ref the item, with the connection that admits this reader. Another connection may import it for others */
    record Admitted(
            ItemRef ref,
            @Nullable Long parentId,
            AdmittedWorkItemDTO item,
            @Nullable String revision,
            @Nullable Batch proof) {
        boolean matches(@Nullable Admitted current) {
            return current != null
                    && ref.equals(current.ref())
                    && Objects.equals(parentId, current.parentId())
                    && item.equals(current.item())
                    && Objects.equals(revision, current.revision());
        }
    }

    public List<Admitted> admit(long workspaceId, long accountId, List<Candidate> rows) {
        return read(workspaceId, accountId, rows, null);
    }

    /** {@link #admit} again after the provider calls: only a proof of the first pass opens live work now. */
    public List<Admitted> recheck(long workspaceId, long accountId, List<Candidate> rows, Set<Batch> proofs) {
        return read(workspaceId, accountId, rows, proofs);
    }

    private List<Admitted> read(long workspaceId, long accountId, List<Candidate> rows, @Nullable Set<Batch> proofs) {
        var live = new HashMap<Long, Batch>();
        var imports = new ArrayList<ItemRef>();
        var previews = new HashMap<Long, Preview>();
        for (var row : rows) {
            if (row.workspaceId() != workspaceId
                    || !Objects.equals(row.sourceTool(), row.ref().sourceTool())) continue;
            var tool = row.sourceTool();
            if (tool == null) {
                submitted(row).ifPresent(preview -> previews.put(row.id(), preview));
            } else {
                var ref = row.ref();
                if (manifests
                        .manifestFor(IntegrationKind.fromName(tool))
                        .filter(manifest ->
                                manifest.reviewContribution().observes().contains(ref.kind()))
                        .isPresent()) imports.add(ref);
            }
        }
        if (!imports.isEmpty()) {
            var batch = List.copyOf(imports);
            for (var reader : readers) {
                if (reader instanceof ItemReferenceSource.Local) {
                    merge(batch, previews, reader.preview(workspaceId, accountId, batch), false);
                } else if (proofs == null && reader instanceof ItemReferenceSource.Live source) {
                    var proof = source.authorize(workspaceId, accountId, batch);
                    var found = proof.recheck();
                    merge(batch, previews, found, true);
                    found.keySet().forEach(id -> live.put(id, proof));
                }
            }
            if (proofs != null) {
                for (var proof : proofs) merge(batch, previews, proof.recheck(), true);
            }
        }
        var result = new ArrayList<Admitted>();
        for (var row : rows) {
            if (row.workspaceId() != workspaceId) continue;
            var preview = previews.get(row.id());
            if (preview == null
                    || !(preview.reference() instanceof ProviderReference.Visible visible)
                    || !"AVAILABLE".equals(visible.availability())) continue;
            if (visible.place() instanceof ProviderReference.VisiblePlace place
                    && (!place.origin().equals(visible.origin()) || !"AVAILABLE".equals(place.availability())))
                continue;
            var item = new AdmittedWorkItemDTO(
                    Long.toString(row.id()),
                    row.kind(),
                    visible,
                    preview.lastActivityAt(),
                    preview.lastActivityAt() == null ? null : preview.lastActivityKind());
            var ref = row.sourceTool() == null
                    ? row.ref()
                    : row.selected(visible.origin().sourceKey()).orElse(null);
            if (ref != null)
                result.add(new Admitted(ref, row.parent(ref), item, preview.revision(), live.get(row.id())));
        }
        return result;
    }

    /** A local reader names the connection that admits the reader. A live proof belongs to the connection it asked. */
    private static void merge(
            List<ItemRef> batch, Map<Long, Preview> previews, Map<Long, Preview> found, boolean ownConnection) {
        for (var ref : batch) {
            var value = found.get(ref.itemId());
            if (value != null
                    && value.reference() instanceof ProviderReference.Visible visible
                    && visible.kind().equals(ref.kind().value())
                    && visible.origin().provider().equals(ref.sourceTool())
                    && (!ownConnection || visible.origin().sourceKey().equals(String.valueOf(ref.connectionId())))) {
                previews.merge(
                        ref.itemId(), value, (left, right) -> new Preview(ProviderReference.UNAVAILABLE, null, null));
            }
        }
    }

    private Optional<Preview> submitted(Candidate row) {
        var version = row.version();
        if (version == null || row.capturedAt() == null || row.connections().length != 0) return Optional.empty();
        return words.submission(row.kind()).map(source -> {
            var origin = new ProviderReference.Origin(source.sourceKey(), source.tool(), source.toolName(), null);
            var noun = new ProviderReference.Noun(
                    source.name().one(), source.name().many());
            var reference = new ProviderReference.Visible(
                    "AVAILABLE",
                    Long.toString(row.id()),
                    row.kind(),
                    origin,
                    noun,
                    null,
                    row.title(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
            return new Preview(reference, row.capturedAt(), version.toString(), "SUBMITTED");
        });
    }
}
