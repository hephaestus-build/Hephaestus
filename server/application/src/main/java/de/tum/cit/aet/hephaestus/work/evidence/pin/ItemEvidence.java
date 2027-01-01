package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
class ItemEvidence implements WorkReads {
    private static final JsonMapper JSON = EvidenceService.JSON;
    private final ArtifactIndex index;
    private final PersonDataCopyFence fence;
    private final Clock clock;
    private final @Nullable SharedParts parts;

    ItemEvidence(ArtifactIndex index, PersonDataCopyFence fence, Clock clock, @Nullable EvidenceObjects objects) {
        this.index = index;
        this.fence = fence;
        this.clock = clock;
        parts = objects == null ? null : new SharedParts(index, objects, clock);
    }

    private record Body(ItemContent content, Optional<Gap> gap) {}

    private static String identity(Authorized reader, Address address, String visibility) {
        return new CanonicalDigest()
                .add(reader.provider())
                .add(Long.toString(reader.workspaceId()))
                .add(Long.toString(reader.connectionId()))
                .add(JSON.writeValueAsString(address))
                .add(visibility)
                .hex();
    }

    private static String authority(Read read) {
        return new CanonicalDigest()
                .add("read")
                .add(read.cause().toString())
                .add(Long.toString(read.reader().accountId()))
                .add(Long.toString(read.reader().connectionId()))
                .hex();
    }

    @Override
    public Result open(Read read, Address address) {
        if (parts == null || !clock.instant().isBefore(read.expiresAt())) return new Unread(Gap.UNAVAILABLE);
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
            dependencies.add(
                    SourceDependencies.connection(reader.workspaceId(), reader.connectionId(), reader.provider()));
            content.writers().forEach(writer -> dependencies.add(SourceDependencies.writer(writer)));
            var id = identity(reader, exact, visibility.get());
            var row = parts.keep(
                    reader.workspaceId(),
                    id,
                    body,
                    read.expiresAt(),
                    List.copyOf(dependencies),
                    List.of(),
                    () -> visibility.equals(reader.visibility(exact)));
            return stored(read, new Reference(exact, row.id()), parts);
        } catch (SecurityException denied) {
            return new Unread(Gap.REFUSED);
        }
    }

    @Override
    public Result open(Read read, Reference reference) {
        if (parts == null || !clock.instant().isBefore(read.expiresAt())) return new Unread(Gap.UNAVAILABLE);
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
        var request = index.requestFor(workspace, reference.object()).orElseThrow(SecurityException::new);
        var row = index.find(workspace, request).orElseThrow(SecurityException::new);
        if (!reference.object().equals(row.id()) || row.metadata() == null) return new Unread(Gap.UNAVAILABLE);
        var key = new CanonicalDigest()
                .add(authority(read))
                .add(reference.object().toString())
                .hex();
        var receipt = new ArtifactIndex.Metadata(
                key,
                authority(read),
                JSON.valueToTree(reference),
                0,
                reader.accountId() > 0 ? List.of(reader.accountId()) : List.of(),
                Objects.requireNonNull(row.metadata()).dependencies(),
                null);
        var expires = row.expiresAt().isBefore(read.expiresAt()) ? row.expiresAt() : read.expiresAt();
        if (!clock.instant().isBefore(expires)) return new Unread(Gap.UNAVAILABLE);
        index.recordRead(workspace, key, reference.object(), expires, receipt);
        return new Opened(reference, body.content(), body.gap());
    }

    @Override
    public List<Reference> references(Read read) {
        if (!clock.instant().isBefore(read.expiresAt())) return List.of();
        return index.reads(read.reader().workspaceId(), authority(read)).stream()
                .map(node -> JSON.treeToValue(node, Reference.class))
                .filter(ref -> read.reader().visibility(ref.address()).isPresent())
                .toList();
    }
}
