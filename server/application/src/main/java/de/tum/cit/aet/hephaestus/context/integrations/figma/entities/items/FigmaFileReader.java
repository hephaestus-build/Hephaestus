package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Standing;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Saved cases and personal pins have a requester. Keep that reader's checks on every open. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FigmaFileReader implements SourceOperationManifest.Reader {
    private final FigmaFileSource source;
    private final AccountIdentityQuery accounts;
    // The catalog that binds readers also discovers this manifest.
    private final ObjectProvider<ItemReaders> readers;

    private record Admission(
            Authorized reader, Address address, PersonIdentity writer, Standing standing, Proof proof) {}

    @Override
    public Optional<Proof> authorize(Access access, ItemRef item, String revision) {
        return admitted(access, item, revision).map(Admission::proof);
    }

    @Override
    public Optional<Standing> standing(Access access, ItemRef item) {
        return admitted(access, item, null).map(Admission::standing);
    }

    private Optional<Admission> admitted(Access access, ItemRef item, @Nullable String revision) {
        Long connection = item.connectionId();
        if (!access.isForItsPerson() || item.workspaceId() != access.workspaceId() || connection == null)
            return Optional.empty();
        var current = source.current(item);
        if (current.isEmpty()) return Optional.empty();
        var row = current.orElseThrow();
        var file = row.file();
        String author = row.author();
        if (author == null || (revision != null && !revision.equals(file.version()))) return Optional.empty();
        var writer = new PersonIdentity(row.server(), author, null);
        var owner = accounts.resolveActiveAccountIds(row.server(), List.of(author), null)
                .get(author);
        if (owner == null) return Optional.empty();
        var address =
                Address.item(FigmaSync.KIND, file.item()).parts(PartType.NODE).at(file.version());
        var purpose = access.audience().equals("PERSONAL") ? ItemReaders.Purpose.PERSONAL : ItemReaders.Purpose.CASE;
        Authorized reader;
        try {
            reader = readers.getObject().bind(access.workspaceId(), connection, access.accountId(), purpose);
            if (reader.visibility(address).filter(file.projection()::equals).isEmpty()) return Optional.empty();
        } catch (SecurityException refused) {
            return Optional.empty();
        }
        var selection = new CanonicalDigest()
                .add(file.projection())
                .add(Long.toString(connection))
                .add(Long.toString(row.lifecycle()))
                .add(Long.toString(access.accountId()))
                .hex();
        var version = new CanonicalDigest()
                .add(selection)
                .add(file.item())
                .add(file.version())
                .add(Long.toString(row.credential()))
                .hex();
        var proof = new Proof(
                Instant.MAX,
                List.of(selection, version, SourceDependencies.writer(writer)),
                List.of(access.accountId(), owner).stream().distinct().toList());
        return Optional.of(new Admission(reader, address, writer, new Standing(Instant.MAX, selection), proof));
    }

    @Override
    public List<Section> read(Access access, ItemSnapshot pinned) {
        String revision = pinned.version().value();
        var accepted = admitted(access, pinned.item(), revision);
        if (accepted.isEmpty()) return List.of();
        var admission = accepted.orElseThrow();
        if (!(admission.reader().open(admission.address()) instanceof Content content)
                || content.gap().isPresent()
                || !revision.equals(content.value().version())
                || !admission.address().item().equals(content.value().item())
                || content.value().parts().isEmpty()) return List.of();
        var text = content.value().parts().stream()
                .map(part -> part.partKey() + " " + part.fields().getOrDefault("type", "") + " " + part.content())
                .collect(Collectors.joining("\n", "", "\n"));
        var entry = new Entry(
                FigmaFileDescriptor.NODES.value() + "/" + admission.address().item(),
                revision,
                "item/nodes.txt",
                text,
                null,
                null,
                null,
                List.of(),
                FigmaFileDescriptor.NODES,
                null,
                List.of(admission.writer()));
        return List.of(new Section("record", "complete", List.of(entry), List.of()));
    }
}
