package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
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
    public void clear(ItemRef item, PartType type) {
        remove(item, type);
    }

    private void remove(ItemRef item, PartType type) {
        relations.clear(item.workspaceId(), Objects.requireNonNull(item.connectionId()), item.itemId(), type);
        imports.words(item, "");
    }

    /**
     * Replace links and search terms together. Supply only text visible to every reader of this import.
     *
     * @param parts the words of each part of this type, by its key
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stored(ItemRef item, PartType type, String version, List<URI> own, Map<String, String> parts) {
        store(item, version, own, Map.of(type, parts));
    }

    /**
     * The same for an item with words in parts of more than one type, such as a text and its comments. One call takes
     * all of them: an item has one set of search terms, so a second call would replace those of the first.
     *
     * @param parts for each part type, the words of its parts by key. A type without parts loses its links
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stored(ItemRef item, String version, List<URI> own, Map<PartType, Map<String, String>> parts) {
        store(item, version, own, parts);
    }

    private void store(ItemRef item, String version, List<URI> own, Map<PartType, Map<String, String>> parts) {
        String id = Long.toString(item.itemId());
        var reader = reader(item).orElse(null);
        if (reader == null) {
            parts.keySet().forEach(type -> remove(item, type));
            return;
        }
        var words = new ArrayList<String>();
        parts.forEach((type, keyed) -> {
            var text = new ItemContent(
                    id,
                    version,
                    keyed.entrySet().stream()
                            .map(part -> new ItemContent.Part(
                                    type, part.getKey(), version, ItemContent.Format.TEXT, part.getValue()))
                            .toList());
            var source = Address.item(item.kind().value(), id).parts(type).at(version);
            relations.mentions(reader, source, text, own, true);
            words.addAll(keyed.values());
        });
        imports.words(item, String.join("\n", words));
    }

    /**
     * For an item that has no text of its own, such as a design file: its links lead to it, and the values of its
     * fields are its search terms.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stored(ItemRef item, String version, List<URI> own, Collection<String> fields) {
        String id = Long.toString(item.itemId());
        var reader = reader(item).orElse(null);
        if (reader != null)
            relations.mentions(
                    reader,
                    Address.item(item.kind().value(), id).at(version),
                    new ItemContent(id, version, List.of()),
                    own,
                    true);
        imports.words(item, reader == null ? "" : String.join("\n", fields));
    }

    private Optional<Authorized> reader(ItemRef item) {
        try {
            return Optional.of(readers.getObject()
                    .bind(
                            item.workspaceId(),
                            Objects.requireNonNull(item.connectionId()),
                            0,
                            ItemReaders.Purpose.WORK));
        } catch (SecurityException unavailable) {
            // A disabled connection cannot supply the origin for the replacement text.
            return Optional.empty();
        }
    }
}
