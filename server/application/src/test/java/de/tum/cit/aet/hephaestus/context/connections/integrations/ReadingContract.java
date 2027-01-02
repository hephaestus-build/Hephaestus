package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a reader owes for an answer. It is the same for each tool and for the simulated one. The test of an integration
 * opens through {@link #open}, and a test that has the reader of a connection reads one item through {@link #item}.
 * The records of the answer refuse what they can see alone, such as two parts with one key. These checks need the
 * declaration of the kind or a second read.
 */
public final class ReadingContract {
    private ReadingContract() {}

    /** Opens the address as the framework does and checks what the integration answers. */
    public static <A extends AccessParameters> Content open(ItemParts<A> source, ItemAccess<A> access, Address asked) {
        return answer(Objects.requireNonNull(source.kinds().get(asked.kind())), asked, source.open(access, asked));
    }

    /** The answer of an integration for an address without a field and without a location. */
    public static Content answer(Kind kind, Address asked, Answer answer) {
        assertThat(answer).as("an answer with content").isInstanceOf(Content.class);
        var content = (Content) answer;
        var value = content.value();
        assertThat(value.item()).isEqualTo(asked.item());
        var type = asked.partType().orElse(null);
        if (type == null) {
            assertThat(value.parts())
                    .as("an item answers with its fields and with no part")
                    .isEmpty();
            assertThat(value.versions())
                    .as("nobody asked for the saved versions")
                    .isEmpty();
            assertThat(kind.roles())
                    .as("the kind declares the role of each person")
                    .containsAll(value.people().stream()
                            .map(ItemContent.Person::role)
                            .toList());
            assertThat(kind.parts().keySet())
                    .as("a count names a declared part type")
                    .containsAll(value.counts().keySet());
            return content;
        }
        assertThat(kind.parts()).as("the kind declares the part type").containsKey(type);
        for (var part : value.parts()) {
            assertThat(part.partType())
                    .as("each part has the type that was asked for")
                    .isEqualTo(type);
            assertThat(Address.fits(part.partKey()))
                    .as("a key fits a reference")
                    .isTrue();
            for (var other : pointed(part))
                assertThat(kind.parts())
                        .as("a part points to a part of a declared type")
                        .containsKey(other.partType());
        }
        if (asked.partKey().isPresent())
            assertThat(value.parts()).as("the part that was asked for").isNotEmpty();
        return content;
    }

    private static List<ItemContent.PartRef> pointed(ItemContent.Part part) {
        var found = new ArrayList<ItemContent.PartRef>();
        var parent = part.parent();
        if (parent != null) found.add(parent);
        var about = part.about();
        if (about != null) found.add(about.part());
        var now = part.aboutNow();
        if (now != null) found.add(now.part());
        return found;
    }

    /**
     * Reads one item as each caller does: the item and each of its fields, the parts of each declared type, each part
     * again by its key and each field of a part. Then it lists the keys of each type.
     *
     * @param item the item at the version to read
     * @return the parts of each type that answered, so that a test can see what its item had
     */
    public static Map<PartType, List<ItemContent.Part>> item(ItemParts.Authorized reader, Address item) {
        var kind = reader.describe(item).orElseThrow();
        var opened = answer(kind, item, reader.open(item)).value();
        opened.fields()
                .forEach((name, value) -> assertThat(reader.open(item.field(name)))
                        .as("a field of the item is cited by its name")
                        .isInstanceOfSatisfying(Content.class, only -> {
                            assertThat(only.value().fields()).isEqualTo(Map.of(name, value));
                            assertThat(only.value().people()).isEmpty();
                        }));
        var read = new LinkedHashMap<PartType, List<ItemContent.Part>>();
        kind.parts().forEach((type, declared) -> {
            // A part that changes on its own is not fixed by the version of the item.
            var all = (declared.ownVersion() ? item.now() : item).parts(type);
            if (!(reader.open(all) instanceof Content listed)) return;
            var parts = answer(kind, all, listed).value().parts();
            read.put(type, parts);
            for (var part : parts) {
                if (declared.hasWriter() && listed.gap().isEmpty())
                    assertThat(part.by()).as("a written part names its writer").isNotNull();
                var one = all.part(part.ref()).at(part.version());
                assertThat(reader.open(one))
                        .as("a part opens again by its key at its version")
                        .isInstanceOfSatisfying(Content.class, again -> {
                            var first = again.value().parts().getFirst();
                            assertThat(first.ref()).isEqualTo(part.ref());
                            assertThat(first.content()).isEqualTo(part.content());
                        });
                part.fields()
                        .forEach((name, value) -> assertThat(reader.open(one.field(name)))
                                .as("a field of a part is cited by its name")
                                .isInstanceOfSatisfying(Content.class, only -> {
                                    var owner = only.value().parts().getFirst();
                                    assertThat(owner.ref()).isEqualTo(part.ref());
                                    assertThat(owner.fields()).isEqualTo(Map.of(name, value));
                                    assertThat(owner.content()).isEmpty();
                                    assertThat(owner.says(name + ": " + value)).isTrue();
                                }));
            }
            // An empty search lists each part of the type once. Only a complete list says that no other part exists.
            var list = reader.search(new Search(all.at(listed.value().version()), "", new Page(0, 100)));
            var keys = list.items().stream()
                    .map(found -> found.partKey().orElseThrow())
                    .toList();
            assertThat(keys).doesNotHaveDuplicates();
            if (list.gap().isEmpty() && listed.gap().isEmpty())
                assertThat(keys)
                        .as("a complete list has the key of each part")
                        .containsExactlyInAnyOrderElementsOf(parts.stream()
                                .map(ItemContent.Part::partKey)
                                .distinct()
                                .toList());
        });
        return read;
    }
}
