package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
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
    private final ItemReaders readers;
    private final ItemDescriptorRegistry descriptors;
    private final StoredWorkReads sources;
    private final Members members;
    private final People people;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<Snapshot> capture(Access access, String work, @Nullable String revision) {
        if (access.automaticReview()) {
            if (revision == null || !access.ownerKind().equals("review")) return Optional.empty();
            if (destination(access, work, revision, 0).isEmpty()) return Optional.empty();
            fetchMissing(access, work, revision);
            var now = clock.instant();
            // The pin holds the destination, not a copy of the work. Each read checks access again.
            return destination(access, work, revision, 0)
                    .map(keys -> new Snapshot(
                            revision,
                            now,
                            Instant.MAX,
                            keys,
                            List.of(),
                            List.of(),
                            UUID.randomUUID().toString()));
        }
        return copy(access, work, revision);
    }

    /**
     * The reads of a run find only what is stored. A webhook stores a pull request without proof that its reviews and
     * comments are all there, so the tool is asked for what is missing before the run starts.
     */
    private void fetchMissing(Access access, String work, String revision) {
        var read = resolve(access, work, clock.instant()).orElse(null);
        if (read == null) return;
        try {
            var pin = read.source().pin(read.item(), new ItemVersion(revision, null));
            if (read.matches(pin)) read.operation().reader().prepare(access, pin);
        } catch (ItemCaptureException unavailable) {
            // The stored work stays as it is, and the read of each part names its own gap.
        }
    }

    private Optional<Snapshot> copy(Access access, String work, @Nullable String revision) {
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

            List<Section> sections = List.of();
            var operation = read.operation();
            if (read.item().kind().isCapturedWork()) {
                var admitted =
                        operation.admit(access.workspaceId(), operation.reader().read(access, pin));
                if (admitted.isEmpty()) return Optional.empty();
                sections = admitted.get();
            } else if (operation.reader().prepare(access, pin)) {
                before = resolve(access, work, asOf).flatMap(current -> authorize(access, current, exact));
                if (before.isEmpty()) return Optional.empty();
            }

            // The adapter can do I/O. Re-read the workspace, item and all grants after that window.
            var after = resolve(access, work, asOf).flatMap(current -> authorize(access, current, exact));
            if (after.isEmpty() || !holds(after.get(), sealed(before.get().dependencies()))) return Optional.empty();
            // The later proof also names what arrived while the adapter read, so an erasure of it reaches this copy.
            var grant = after.get();
            var limit = before.get().expiresAt();
            var expiry = grant.expiresAt().isBefore(limit) ? grant.expiresAt() : limit;
            if (!expiry.isAfter(clock.instant())) return Optional.empty();
            return Optional.of(new Snapshot(
                    exact,
                    asOf,
                    expiry,
                    sealed(grant.dependencies()),
                    grant.accounts(),
                    sections,
                    UUID.randomUUID().toString()));
        } catch (ItemCaptureException | IllegalArgumentException unavailable) {
            return Optional.empty();
        }
    }

    @Override
    public boolean permits(Access access, String work, String revision, List<String> dependencies) {
        if (!validRevision(revision) || dependencies.isEmpty()) return false;
        if (access.automaticReview())
            return destination(access, work, revision, 0)
                    .filter(dependencies::equals)
                    .isPresent();
        try {
            return resolve(access, work, clock.instant())
                    .flatMap(read -> authorize(access, read, revision))
                    .filter(grant -> holds(grant, dependencies))
                    .isPresent();
        } catch (ItemCaptureException | IllegalArgumentException unavailable) {
            return false;
        }
    }

    @Override
    public boolean confirmsReaders(Access access, String work, String revision) {
        if (!access.automaticReview() || !validRevision(revision)) return false;
        try {
            var item = items.find(access.workspaceId(), Long.parseLong(work))
                    .filter(row -> !row.removed())
                    .map(ItemIndexService.IndexedItem::ref)
                    .orElse(null);
            if (item == null || item.connectionId() == null) return false;
            var version = new ItemVersion(revision, null).provider();
            return readers.bind(access.workspaceId(), item.connectionId(), 0, ItemReaders.Purpose.REVIEW)
                    .confirmsReaders(Address.item(item.kind().value(), work).at(version.value()));
        } catch (IllegalArgumentException | SecurityException denied) {
            return false;
        }
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<Snapshot> captureCase(Access access, String work, String revision) {
        return copy(access, work, revision).flatMap(copy -> {
            var accounts = new TreeSet<>(copy.accounts());
            accounts.add(access.accountId());
            return standing(access, work, accounts).map(key -> {
                // This key takes the place of the seal. An erasure still finds the copy by all other keys.
                var keys = new ArrayList<>(copy.dependencies());
                keys.set(keys.size() - 1, key);
                return copy.dependingOn(sealed(keys));
            });
        });
    }

    @Override
    public boolean permitsCase(Access access, String work, List<Long> accounts, List<String> dependencies) {
        if (dependencies.size() < 2) return false;
        var keys = dependencies.subList(0, dependencies.size() - 1);
        return dependencies.equals(sealed(keys))
                && standing(access, work, accounts).filter(keys::contains).isPresent();
    }

    /** One key for the access of the admin and the AI choices of the people, without the version of the work. */
    private Optional<String> standing(Access access, String work, Collection<Long> accounts) {
        if (!access.ownerKind().equals("case")) return Optional.empty();
        try {
            var read = resolve(access, work, clock.instant()).orElse(null);
            if (read == null) return Optional.empty();
            var standing = read.operation().reader().standing(access, read.item());
            if (standing.isEmpty() || !standing.get().expiresAt().isAfter(clock.instant())) return Optional.empty();
            var key = new CanonicalDigest()
                    .add("standing")
                    .add(standing.get().key())
                    .add(Long.toString(access.accountId()))
                    .add(Long.toString(access.generation()));
            key.addInt(read.dependencies().size());
            read.dependencies().forEach(key::add);
            var ids = new TreeSet<>(accounts);
            var views = people.findAll(ids);
            for (var id : ids) {
                var view = views.get(id);
                if (view == null || view.erased()) return Optional.empty();
                key.add(id.toString()).add(String.valueOf(view.aiChoice()));
            }
            return Optional.of(key.hex());
        } catch (ItemCaptureException | IllegalArgumentException unavailable) {
            return Optional.empty();
        }
    }

    @Override
    public boolean permitsReader(
            Access original, long readerAccountId, String work, String revision, List<String> dependencies) {
        if (readerAccountId <= 0 || !validRevision(revision) || dependencies.isEmpty()) return false;
        if (original.automaticReview())
            return destination(original, work, revision, readerAccountId)
                    .filter(dependencies::equals)
                    .isPresent();
        if (readerAccountId == original.accountId()) return permits(original, work, revision, dependencies);
        if (!Set.of("review", "run").contains(original.ownerKind())
                || !Set.of("PERSONAL", "OPERATIONAL").contains(original.audience())) return false;
        try {
            var now = clock.instant();
            var prior = resolve(original, work, now)
                    .flatMap(read -> authorize(original, read, revision))
                    .filter(grant -> holds(grant, dependencies))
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

    /**
     * Whether all that a stored copy depends on still holds. The work goes on after the copy: a new comment or a
     * finished check adds keys and takes none away. A key that is gone is a withdrawn permission or an erasure.
     * The last stored element seals the list, so a shorter list is not a copy.
     */
    private static boolean holds(Proof current, List<String> stored) {
        if (stored.size() < 2) return false;
        var keys = stored.subList(0, stored.size() - 1);
        return stored.equals(sealed(keys))
                && keys.contains(current.dependencies().getLast())
                && new HashSet<>(current.dependencies()).containsAll(keys);
    }

    private static List<String> sealed(List<String> keys) {
        var seal = new CanonicalDigest().add("seal").addInt(keys.size());
        keys.forEach(seal::add);
        var result = new ArrayList<>(keys);
        result.add(seal.hex());
        return result;
    }

    private static boolean validRevision(String value) {
        return value.length() <= 1024 && !value.isBlank();
    }

    /** A system Review has no personal grant. Bind the same destination as WorkTools.pinned. */
    private Optional<List<String>> destination(Access access, String work, String revision, long viewer) {
        if (!validRevision(revision) || work.length() > 19) return Optional.empty();
        try {
            long id = Long.parseLong(work);
            long workspace = access.workspaceId();
            if (id <= 0 || !Long.toString(id).equals(work) || !mayServe(access, access.audience(), clock.instant()))
                return Optional.empty();
            var selected =
                    items.find(workspace, id).filter(row -> !row.removed()).map(ItemIndexService.IndexedItem::ref);
            if (selected.isEmpty()) return Optional.empty();
            var item = selected.get();
            var connection = item.connectionId();
            if (connection == null || item.workspaceId() != workspace || item.itemId() != id) return Optional.empty();
            var providerVersion = new ItemVersion(revision, null).provider();
            var bound = readers.review(workspace, connection, item.kind().value(), work, providerVersion.value());
            var address = bound.address();
            var projection = bound.reader().visibility(address);
            if (projection.isEmpty()) return Optional.empty();
            if (viewer > 0) {
                var member = readers.bind(workspace, connection, viewer, ItemReaders.Purpose.VIEW);
                if (!member.visibility(address).equals(projection)) return Optional.empty();
            }
            var keys = descriptors.descriptorFor(item.kind()).flatMap(descriptor -> dependencies(item, descriptor));
            if (keys.isEmpty() || !projection.equals(bound.reader().visibility(address))) return Optional.empty();
            var result = new ArrayList<>(keys.get());
            result.add(new CanonicalDigest()
                    .add(item.kind().value())
                    .add(address.partType().map(PartType::wire).orElse("item"))
                    .add(revision)
                    .add(projection.get())
                    .add(access.audience())
                    .add(Long.toString(access.generation()))
                    .hex());
            return Optional.of(sealed(result));
        } catch (IllegalArgumentException | SecurityException denied) {
            return Optional.empty();
        }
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
                || (!item.kind().isCapturedWork() && item.connectionId() == null)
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
        var purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        var descriptor = descriptors.descriptorFor(item.kind());
        if (descriptor.isEmpty()) return Optional.empty();
        var operation = SourceOperation.declare(manifest.get(), descriptor.get(), tool == null, purpose);
        if (operation.isEmpty()) return Optional.empty();
        var source = sources.pins(item);
        if (source.isEmpty()) return Optional.empty();
        var check = sources.permissions(item);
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
        return items.parentId(ancestor).isEmpty() ? Optional.of(keys) : Optional.empty();
    }

    private Optional<ItemRef> parent(ItemRef item, ItemKind kind) {
        Long id = items.parentId(item).orElse(null);
        if (id == null) return Optional.empty();
        return items.find(item.workspaceId(), id)
                .filter(row -> !row.removed())
                .map(ItemIndexService.IndexedItem::ref)
                .filter(parent -> parent.itemId() == id
                        && parent.workspaceId() == item.workspaceId()
                        && parent.kind().equals(kind)
                        && Objects.equals(item.connectionId(), parent.connectionId())
                        && Objects.equals(item.sourceTool(), parent.sourceTool()));
    }

    private boolean mayServe(Access access, String audience, Instant requestedAt) {
        if (audience.equals("BOARD")
                && !access.ownerKind().equals("review")
                && !access.ownerKind().equals("run")) return false;
        Members.Audience request;
        if (access.accountId() == 0) {
            if (audience.equals("BOARD") || access.ownerKind().equals("case")) return false;
            request = new Members.Nobody();
        } else if (audience.equals("BOARD")) {
            request = new Members.Board(access.accountId());
        } else {
            request = new Members.People(Set.of(access.accountId()));
        }
        return members.mayServe(new Members.Work(access.workspaceId(), request, ServingUse.STARTED_REVIEW, requestedAt))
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

        // Preserve the adapter keys for erasure. Bind them to this item and reader independently of the
        // invocation owner: a review pins it and its authenticated run reads it. The keys and the people are not
        // in the binding, because both grow while the work goes on.
        var item = read.item();
        var binding = new CanonicalDigest()
                .add(read.operation().key())
                .add(read.operation().version().value())
                .add(read.operation().purpose().name())
                .add(Long.toString(item.workspaceId()))
                .add(Long.toString(item.itemId()))
                .add(Objects.toString(item.connectionId()))
                .add(item.kind().value())
                .add(revision)
                .add(Long.toString(access.accountId()))
                .add(Long.toString(access.generation()))
                .add(access.audience())
                .add(
                        switch (access.ownerKind()) {
                            case "review", "run" -> "review";
                            default -> access.ownerKind();
                        });
        var keys = new TreeSet<>(grant.dependencies());
        keys.addAll(read.dependencies());
        var dependencies = new ArrayList<>(keys);
        dependencies.add(binding.hex());
        return Optional.of(new Proof(grant.expiresAt(), dependencies, List.copyOf(accounts), grant.content()));
    }

    private record Read(ItemRef item, WorkPins source, SourceOperation operation, List<String> dependencies) {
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
