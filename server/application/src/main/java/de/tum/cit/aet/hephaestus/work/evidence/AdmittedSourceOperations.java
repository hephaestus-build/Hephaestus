package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.contract.ItemReaders;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemSourceRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class AdmittedSourceOperations implements SourceOperations {
    private final ItemIndexService items;
    private final ItemOrigins.References origins;
    private final IntegrationManifestRegistry manifests;
    private final Connections connections;
    private final ItemDescriptorRegistry descriptors;
    private final ItemSourceRegistry sources;
    private final List<ItemSourceAccess> permissions;
    private final ClasspathSourceCatalogRegistry catalog;
    private final Members members;
    private final ItemReaders readers;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<Snapshot> capture(Access access, String work, @Nullable String revision) {
        if (revision != null && !validRevision(revision)) return Optional.empty();
        try {
            var asOf = clock.instant();
            var target = resolve(access, work, asOf);
            if (target.isEmpty()) return Optional.empty();
            var read = target.get();
            if (read.item().kind().isCapturedWork()
                    && (revision == null || !access.ownerKind().equals("review"))) return Optional.empty();
            var requested = revision == null ? null : new ItemVersion(revision, null);
            Optional<Proof> prior = revision == null ? Optional.empty() : authorize(access, read, revision);
            if (revision != null && prior.isEmpty()) return Optional.empty();
            var pin = read.source().pin(read.item(), requested);
            String exact = pin.version().value();
            if (!read.matches(pin) || (revision != null && !revision.equals(exact))) return Optional.empty();
            var before = prior.or(() -> authorize(access, read, exact));
            if (before.isEmpty()) return Optional.empty();

            var operation = read.operation();
            var sections = operation.admit(operation.reader().read(access, pin));
            if (sections.isEmpty()) return Optional.empty();

            // The adapter can do I/O. Re-read the workspace, item and all grants after that window.
            var after = resolve(access, work, asOf).flatMap(current -> authorize(access, current, exact));
            if (after.isEmpty()
                    || !before.get().dependencies().equals(after.get().dependencies())) return Optional.empty();
            var grant = before.get();
            var limit = after.get().expiresAt();
            var expiry = grant.expiresAt().isBefore(limit) ? grant.expiresAt() : limit;
            if (!expiry.isAfter(clock.instant())) return Optional.empty();
            return Optional.of(new Snapshot(
                    exact,
                    asOf,
                    expiry,
                    grant.dependencies(),
                    grant.accounts(),
                    sections.get(),
                    UUID.randomUUID().toString()));
        } catch (ItemCaptureException | IllegalArgumentException unavailable) {
            return Optional.empty();
        }
    }

    @Override
    public boolean permits(Access access, String work, String revision, List<String> dependencies) {
        if (!validRevision(revision) || dependencies.isEmpty()) return false;
        try {
            return resolve(access, work, clock.instant())
                    .flatMap(read -> authorize(access, read, revision))
                    .filter(grant -> grant.dependencies().equals(dependencies))
                    .isPresent();
        } catch (ItemCaptureException | IllegalArgumentException unavailable) {
            return false;
        }
    }

    @Override
    public boolean permitsReader(
            Access original, long readerAccountId, String work, String revision, List<String> dependencies) {
        if (readerAccountId <= 0 || !validRevision(revision) || dependencies.isEmpty()) return false;
        if (readerAccountId == original.accountId()) return permits(original, work, revision, dependencies);
        if (!Set.of("review", "run").contains(original.ownerKind())
                || !Set.of("PERSONAL", "OPERATIONAL").contains(original.audience())) return false;
        try {
            var now = clock.instant();
            var prior = resolve(original, work, now)
                    .flatMap(read -> authorize(original, read, revision))
                    .filter(grant -> grant.dependencies().equals(dependencies))
                    .orElse(null);
            if (prior == null || prior.content() == null || prior.content().isBlank()) return false;
            var reader = new Access(
                    original.workspaceId(),
                    readerAccountId,
                    original.ownerKind(),
                    original.ownerId(),
                    original.generation(),
                    original.audience());
            return resolve(reader, work, now)
                    .flatMap(read -> authorize(reader, read, revision))
                    .filter(grant -> Objects.equals(prior.content(), grant.content())
                            && prior.expiresAt().isAfter(clock.instant()))
                    .isPresent();
        } catch (ItemCaptureException | IllegalArgumentException unavailable) {
            return false;
        }
    }

    private static boolean validRevision(String value) {
        return value.length() <= 1024 && !value.isBlank();
    }

    private Optional<Read> resolve(Access access, String work, Instant requestedAt) {
        if (work.length() > 19) return Optional.empty();
        long id = Long.parseLong(work);
        if (id <= 0 || !Long.toString(id).equals(work)) return Optional.empty();
        var audience = access.audience();
        if (!Set.of("BOARD", "PERSONAL", "OPERATIONAL").contains(audience)) return Optional.empty();
        if (!mayServe(access, audience, requestedAt)) return Optional.empty();
        var indexed = items.find(access.workspaceId(), id);
        if (indexed.isEmpty() || indexed.get().removed()) return Optional.empty();
        var item = indexed.get().ref();
        if (item.workspaceId() != access.workspaceId()
                || item.itemId() != id
                || !Objects.equals(indexed.get().connectionId(), item.connectionId())
                || item.kind().isCapturedWork() != audience.equals("BOARD")) return Optional.empty();

        var tool = item.sourceTool();
        var origin = tool == null
                ? origins.submission(item.kind().value()).map(ItemOrigins.Submission::tool)
                : Optional.of(tool);
        var manifest = origin.map(IntegrationKind::fromName).flatMap(manifests::manifestFor);
        if (manifest.isEmpty()) return Optional.empty();
        if (tool != null) {
            var declared = connections.tools().get(manifest.get().kind().path());
            if (declared == null || !declared.turnedOn()) return Optional.empty();
        }
        boolean mentor = access.ownerKind().equals("mentor");
        if (mentor
                && !readers.hiddenFromContributions(access.workspaceId(), List.of(id))
                        .isEmpty()) return Optional.empty();
        var purpose = mentor ? SourceUsePurpose.CONVERSATIONAL_MENTORING : SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        var descriptor = descriptors.descriptorFor(item.kind());
        if (descriptor.isEmpty()) return Optional.empty();
        var operation =
                SourceOperation.declare(manifest.get(), descriptor.get(), tool == null, purpose, catalog.current());
        if (operation.isEmpty()) return Optional.empty();
        var source = sources.findSource(item);
        if (source.isEmpty()) return Optional.empty();
        var check = ItemSourceAccess.owner(permissions, item);
        if (check.isEmpty() || !check.get().permits(item, purpose)) return Optional.empty();
        return dependencies(item, descriptor.get()).map(keys -> new Read(item, source.get(), operation.get(), keys));
    }

    /** Erasing an ancestor also retires any snapshot of its children. */
    private Optional<List<String>> dependencies(ItemRef item, ItemDescriptor descriptor) {
        long workspace = item.workspaceId();
        var keys = new ArrayList<String>();
        keys.add(SourceDependencies.item(workspace, item.itemId()));
        var connection = item.connectionId();
        if (connection != null)
            keys.add(SourceDependencies.connection(workspace, connection, Objects.requireNonNull(item.sourceTool())));
        var ancestor = item;
        if (descriptor instanceof ItemDescriptor.Child child) {
            for (var kind : child.ancestors()) {
                var next = parent(ancestor, kind);
                if (next.isEmpty()) return Optional.empty();
                ancestor = next.get();
                keys.add(SourceDependencies.item(workspace, ancestor.itemId()));
            }
        }
        return ancestor.parentId() == null ? Optional.of(keys) : Optional.empty();
    }

    private Optional<ItemRef> parent(ItemRef item, ItemKind kind) {
        Long id = item.parentId();
        if (id == null) return Optional.empty();
        return items.find(item.workspaceId(), id)
                .filter(row -> !row.removed() && Objects.equals(item.connectionId(), row.connectionId()))
                .map(ItemIndexService.IndexedItem::ref)
                .filter(parent -> parent.itemId() == id
                        && parent.workspaceId() == item.workspaceId()
                        && parent.kind().equals(kind)
                        && Objects.equals(item.connectionId(), parent.connectionId())
                        && Objects.equals(item.sourceTool(), parent.sourceTool()));
    }

    private boolean mayServe(Access access, String audience, Instant requestedAt) {
        boolean mentor = access.ownerKind().equals("mentor");
        if (mentor && !audience.equals("PERSONAL")) return false;
        if (audience.equals("BOARD")
                && !access.ownerKind().equals("review")
                && !access.ownerKind().equals("run")) return false;
        Members.Audience request;
        if (access.accountId() == 0) {
            if (audience.equals("BOARD") || mentor || access.ownerKind().equals("calibration")) return false;
            request = new Members.Nobody();
        } else if (audience.equals("BOARD")) {
            request = new Members.Board(access.accountId());
        } else {
            request = new Members.People(Set.of(access.accountId()));
        }
        var use = mentor ? ServingUse.PERSONAL_QUESTION : ServingUse.STARTED_REVIEW;
        return members.mayServe(new Members.Work(access.workspaceId(), request, use, requestedAt))
                instanceof ServingAnswer.Go;
    }

    private Optional<Proof> authorize(Access access, Read read, String revision) {
        var proof = read.operation().reader().authorize(access, read.item(), revision);
        if (proof.isEmpty()) return Optional.empty();
        var grant = proof.get();
        if (!grant.expiresAt().isAfter(clock.instant())
                || grant.dependencies().isEmpty()
                || grant.dependencies().stream().anyMatch(String::isBlank)
                || new HashSet<>(grant.dependencies()).size()
                        != grant.dependencies().size()
                || grant.accounts().stream().anyMatch(id -> id <= 0)
                || (read.item().kind().isCapturedWork() && !grant.accounts().contains(access.accountId())))
            return Optional.empty();
        var accounts = new TreeSet<>(grant.accounts());
        if (access.accountId() > 0) accounts.add(access.accountId());
        if (accounts.isEmpty() && access.audience().equals("PERSONAL")) return Optional.empty();

        // Preserve the adapter keys for erasure. Bind the entire set to this item and reader independently
        // of the invocation owner: a review pins it and its authenticated run reads it.
        var item = read.item();
        var binding = new CanonicalDigest()
                .add(catalog.catalogDigest())
                .add(read.operation().key())
                .add(read.operation().version().value())
                .add(read.operation().purpose().name())
                .add(Long.toString(item.workspaceId()))
                .add(Long.toString(item.itemId()))
                .add(Objects.toString(item.connectionId()))
                .add(Objects.toString(item.sourceId()))
                .add(Objects.toString(item.parentId()))
                .add(revision)
                .add(Long.toString(access.accountId()))
                .add(Long.toString(access.generation()))
                .add(access.audience())
                .add(
                        switch (access.ownerKind()) {
                            case "review", "run" -> "review";
                            default -> access.ownerKind();
                        })
                .addInt(accounts.size());
        for (long account : accounts) binding.add(Long.toString(account));
        var keys = new TreeSet<>(grant.dependencies());
        keys.addAll(read.dependencies());
        keys.forEach(binding::add);
        if (grant.content() != null) binding.add(grant.content());
        var dependencies = new ArrayList<>(keys);
        dependencies.add(binding.hex());
        return Optional.of(new Proof(grant.expiresAt(), dependencies, List.copyOf(accounts), grant.content()));
    }

    private record Read(ItemRef item, ItemSource source, SourceOperation operation, List<String> dependencies) {
        boolean matches(ItemSnapshot pin) {
            if (!item.equals(pin.item())) return false;
            var connection = pin.integration();
            if (connection == null) return item.connectionId() == null;
            return connection.workspaceId() == item.workspaceId()
                    && Objects.equals(item.connectionId(), connection.connectionId())
                    && operation.tool().equals(connection.kind());
        }
    }
}
