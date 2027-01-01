package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
class ItemEvidence implements WorkReads {
    private static final JsonMapper JSON = EvidenceService.JSON;
    private final ItemReaders readers;
    private final ArtifactIndex index;
    private final PersonDataCopyFence fence;
    private final @Nullable SharedParts parts;

    ItemEvidence(ItemReaders readers, ArtifactIndex index, PersonDataCopyFence fence, Clock clock, @Nullable EvidenceObjects objects) {
        this.readers = readers;
        this.index = index;
        this.fence = fence;
        parts = objects == null ? null : new SharedParts(index, objects, clock);
    }

    @Override
    public Authorized bind(long workspaceId, long connectionId, long accountId, Purpose purpose) {
        return readers.bind(workspaceId, connectionId, accountId, purpose);
    }

    @Override
    public Matches find(long workspaceId, String provider, long accountId, Purpose purpose, Find query) {
        return readers.find(workspaceId, provider, accountId, purpose, query);
    }

    record Body(ItemContent content, Optional<Gap> gap) {}

    private static String identity(Authorized reader, Address address, String visibility) {
        return new CanonicalDigest().add(reader.provider()).add(Long.toString(reader.workspaceId()))
                .add(Long.toString(reader.connectionId())).add(JSON.writeValueAsString(address))
                .add(visibility).hex();
    }

    private static String authority(Read read) {
        return new CanonicalDigest().add(read.owner().name()).add(read.cause().toString())
                .add(Long.toString(read.reader().accountId())).add(Long.toString(read.reader().connectionId())).hex();
    }

    @Override
    public Result open(Read read, Address address) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        var reader = read.reader();
        try (var _ = fence.capture()) {
            var visibility = reader.visibility(address);
            if (visibility.isEmpty()) return new Unread(Gap.REFUSED);
            var answer = reader.open(address);
            if (answer instanceof Gap gap) return new Unread(gap);
            var content = (Content) answer;
            var exact = address.at(content.value().version());
            var body = JSON.writeValueAsString(new Body(content.value(), content.gap()));
            if (body.getBytes(StandardCharsets.UTF_8).length > ObjectKey.CAPACITY) return new Unread(Gap.TOO_LARGE);
            var dependencies = new TreeSet<String>();
            dependencies.add(SourceDependencies.connection(reader.workspaceId(), reader.connectionId(), reader.provider()));
            dependencies.add(SourceDependencies.item(reader.workspaceId(), Long.parseLong(address.item())));
            dependencies.add(SourceDependencies.itemImport(reader.workspaceId(), address.importId()));
            content.writers().forEach(writer -> dependencies.add(SourceDependencies.writer(writer)));
            var id = identity(reader, exact, visibility.get());
            var row = parts.keep(reader.workspaceId(), id, body, List.copyOf(dependencies),
                    List.of(), () -> visibility.equals(reader.visibility(exact)));
            return stored(read, new Reference(exact, row.id()), parts);
        } catch (SecurityException denied) {
            return new Unread(Gap.REFUSED);
        }
    }

    @Override
    public Result open(Read read, Reference reference) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        try (var _ = fence.capture()) {
            return stored(read, reference, parts);
        } catch (SecurityException denied) {
            return new Unread(Gap.REFUSED);
        }
    }

    private Result stored(Read read, Reference reference, SharedParts store) {
        var reader = read.reader();
        var address = reference.address();
        long workspace = reader.workspaceId();
        var visibility = reader.visibility(address);
        if (visibility.isEmpty()) return new Unread(Gap.REFUSED);
        var identity = identity(reader, address, visibility.get());
        var text = store.open(workspace, identity, reference.object());
        var body = JSON.readValue(text, Body.class);
        if (!address.item().equals(body.content().item())
                || !address.version().equals(Optional.of(body.content().version()))
                || !visibility.equals(reader.visibility(address))) return new Unread(Gap.REFUSED);
        index.recordRead(workspace, reference.object(), read.owner().name(), read.cause(), authority(read),
                JSON.valueToTree(reference.address()));
        return new Opened(reference, body.content(), body.gap());
    }

    @Override
    public void release(long workspaceId, Owner kind, UUID ownerId) {
        index.release(workspaceId, kind.name(), ownerId);
    }

    @Override
    public List<Reference> references(Read read) {
        return index.reads(read.reader().workspaceId(), authority(read)).stream()
                .map(node -> JSON.treeToValue(node, Reference.class))
                .filter(ref -> read.reader().visibility(ref.address()).isPresent())
                .toList();
    }
}
