package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRelations;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemText {
    private final ObjectProvider<ItemReaders> readers;
    private final ItemRelations relations;
    private final ItemImports imports;

    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(ItemRef item, String part) {
        remove(item, part);
    }

    private void remove(ItemRef item, String part) {
        relations.clear(item.workspaceId(), Objects.requireNonNull(item.connectionId()), item.itemId(), part);
        imports.words(item, "");
    }

    /** Replace links and search terms together. Supply only text visible to every reader of this import. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stored(ItemRef item, String part, String version, List<URI> own, Map<String, String> places) {
        String id = Long.toString(item.itemId());
        var address = new Address(item.kind().value(), id, part, Optional.empty(), Optional.of(version));
        var text = new ItemContent(
                id,
                version,
                places.entrySet().stream()
                        .map(place -> new ItemContent.Part(
                                place.getKey(), ItemContent.Kind.TEXT, place.getValue(), List.of()))
                        .toList());
        Authorized reader;
        try {
            reader = readers.getObject()
                    .bind(item.workspaceId(), Objects.requireNonNull(item.connectionId()), 0, ItemReaders.Purpose.WORK);
        } catch (SecurityException unavailable) {
            // A disabled connection cannot supply the origin for the replacement text.
            remove(item, part);
            return;
        }
        relations.mentions(reader, address, text, own, true);
        imports.words(item, String.join("\n", places.values()));
    }
}
