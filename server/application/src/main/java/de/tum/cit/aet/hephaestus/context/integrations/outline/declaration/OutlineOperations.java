package de.tum.cit.aet.hephaestus.context.integrations.outline.declaration;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Standing;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OutlineOperations implements SourceOperationManifest.Reader {
    private final Outline sources;
    private final OutlineReaders viewers;
    private final OutlineDocumentRepository documents;
    private final OutlineCollectionRepository collections;
    private final OutlineDocumentPermission permission;
    private final AccountIdentityQuery identities;

    @Override
    public Optional<Proof> authorize(Access access, ItemRef item, String revision) {
        return admitted(access, item, revision).map(Admission::proof);
    }

    @Override
    public Optional<Standing> standing(Access access, ItemRef item) {
        return admitted(access, item, null).map(Admission::standing);
    }

    private record Admission(
            Proof proof,
            Standing standing,
            Outline.Server source,
            OutlineReaders.Reader reader,
            long mirrorId,
            List<PersonIdentity> writers) {}

    private Optional<Admission> admitted(Access access, ItemRef item, @Nullable String revision) {
        long workspace = access.workspaceId();
        Long mirrorId = documents.mirrorId(item);
        Long connection = item.connectionId();
        if (!access.isForItsPerson()
                || item.workspaceId() != workspace
                || !DocumentEvents.DOCUMENT.equals(item.kind())
                || !IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                || mirrorId == null
                || connection == null) return Optional.empty();
        var source = sources.recorded(workspace, connection).filter(server -> server.connectionId() == connection);
        if (source.isEmpty()) return Optional.empty();
        var viewer = viewers.viewer(workspace, access.accountId(), source.get());
        if (viewer.isEmpty()) return Optional.empty();
        var selectedIds = documents.readableIds(workspace, source.get(), viewer.get(), List.of(mirrorId));
        if (!viewers.permitted(source.get(), selectedIds).contains(mirrorId)) return Optional.empty();
        var snapshot = documents.snapshot(workspace, connection, mirrorId);
        if (snapshot.isEmpty() || !matches(snapshot.get(), revision)) return Optional.empty();
        var doc = snapshot.get();
        var registration =
                collections.findByWorkspaceIdAndConnectionIdAndCollectionId(workspace, connection, doc.collectionId());
        if (registration.isEmpty()) return Optional.empty();
        var selected = registration.get();
        var checked = selected.getReadersSyncedAt();
        if (checked == null
                || !selected.isEnabled()
                || !checked.isAfter(viewer.get().since())
                || checked.isAfter(viewer.get().now())) return Optional.empty();
        var user = documents
                .documentAccess(workspace, source.get(), viewer.get(), mirrorId, true)
                .orElse(null);
        if (user == null || !Objects.equals(user.version(), doc.version())) return Optional.empty();
        if (user.checkedAt().isBefore(checked)) checked = user.checkedAt();
        var accounts = new TreeSet<Long>();
        accounts.add(access.accountId());
        var writers = permission.identities(workspace, mirrorId);
        if (writers.isEmpty()) return Optional.empty();
        var provider = writers.getFirst().serverId();
        var team = source.get().teamId();
        if (writers.stream()
                .anyMatch(writer -> writer.serverId() != provider || !Objects.equals(writer.teamId(), team)))
            return Optional.empty();
        var subjects =
                writers.stream().map(writer -> writer.subject()).distinct().toList();
        if (doc.createdBySubject() != null && !subjects.contains(doc.createdBySubject())) return Optional.empty();
        var owners = identities.resolveActiveAccountIds(provider, subjects, team);
        if (!owners.keySet().containsAll(subjects)) return Optional.empty();
        accounts.addAll(owners.values());
        var epoch = viewer.get();
        if (!Long.valueOf(epoch.lifecycle()).equals(selected.getReaderLifecycle())
                || !Long.valueOf(epoch.credential()).equals(selected.getReaderCredential())) return Optional.empty();
        var dependencies = new ArrayList<String>();
        writers.stream().map(SourceDependencies::writer).distinct().forEach(dependencies::add);
        var selection = key("selection", selected.getId(), selected.selection().generation(), access.accountId());
        dependencies.add(key("outline", workspace, connection, epoch.lifecycle(), epoch.credential()));
        dependencies.add(selection);
        dependencies.add(key("link", user.identityId()));
        dependencies.add(
                key("document", item.itemId(), mirrorId, String.valueOf(revision), String.valueOf(doc.version())));
        var expiresAt = checked.plus(OutlineReaders.MAX_AGE);
        var proof = new Proof(expiresAt, dependencies, List.copyOf(accounts));
        var standing = new Standing(expiresAt, key("standing", connection, epoch.lifecycle(), selection));
        return Optional.of(new Admission(proof, standing, source.get(), viewer.get(), mirrorId, writers));
    }

    /** Without a revision, any published version matches. */
    private static boolean matches(OutlineDocumentSnapshot doc, @Nullable String revision) {
        String hash = doc.contentHash();
        return hash != null
                && doc.hasBody()
                && !doc.isDeleted()
                && doc.publishedAt() != null
                && doc.outlineRevision() != null
                && (revision == null || doc.itemVersion(hash).value().equals(revision));
    }

    @Override
    public List<Section> read(Access access, ItemSnapshot pinned) {
        String revision = pinned.version().value();
        var admission = admitted(access, pinned.item(), revision);
        if (admission.isEmpty()) return List.of();
        var allowed = admission.get();
        var row = documents.forReader(access.workspaceId(), allowed.source(), allowed.reader(), allowed.mirrorId());
        if (row.isEmpty() || !matches(OutlineDocumentSnapshot.of(row.get()), revision)) return List.of();
        String body = row.get().getBodyMarkdown();
        if (body == null) return List.of();
        var entry = new Entry(
                key("body", access.workspaceId(), pinned.item().itemId(), revision),
                revision,
                "item/document.md",
                body,
                null,
                null,
                null,
                List.of(),
                DocumentContentSource.SOURCE,
                null,
                allowed.writers());
        return List.of(new Section("document", "complete", List.of(entry), List.of()));
    }

    private static String key(Object... fields) {
        var digest = new CanonicalDigest();
        for (var field : fields) digest.add(field.toString());
        return digest.hex();
    }
}
