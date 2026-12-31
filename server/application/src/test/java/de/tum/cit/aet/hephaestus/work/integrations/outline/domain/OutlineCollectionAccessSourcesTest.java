package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.AccessSources;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.GroupAccessSource;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.PersonAccessSource;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.Selection;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutlineCollectionAccessSourcesTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-12-31T00:00:00Z");
    private static final GroupAccessSource WRITERS = new GroupAccessSource("g1", "Writers", "read");
    private static final AccessSources LISTED = new AccessSources(
            "read",
            List.of(WRITERS),
            List.of(
                    new PersonAccessSource("ada", null, "read_write"),
                    new PersonAccessSource("ada", "g1", "read"),
                    new PersonAccessSource("bob", "g1", "read")));

    private static OutlineCollection collection() {
        var collection = new OutlineCollection();
        collection.setId(7L);
        collection.setCollectionId("col");
        return collection;
    }

    @Test
    void shouldKeepAListOnlyForTheSelectionThatWasListedAndWhileItIsEnabled() {
        var collection = collection();
        var listed = collection.selection();

        assertThat(collection.recordAccessSources(new Selection(8, "col", listed.generation()), LISTED, AT))
                .isFalse();
        assertThat(collection.recordAccessSources(new Selection(7, "col", listed.generation() + 1), LISTED, AT))
                .isFalse();
        assertThat(collection.getAccessSources()).isNull();

        assertThat(collection.recordAccessSources(listed, LISTED, AT)).isTrue();
        assertThat(collection.getAccessSources()).isEqualTo(LISTED);
        assertThat(collection.getAccessSourcesListedAt()).isEqualTo(AT);

        collection.setState(MirrorState.PAUSED);
        assertThat(collection.getAccessSources()).isNull();
        assertThat(collection.getAccessSourcesListedAt()).isNull();
        assertThat(collection.recordAccessSources(listed, LISTED, AT)).isFalse();
    }

    @Test
    void shouldRefuseAListThatTheDatabaseShapeCannotExplain() {
        var collection = collection();
        var listed = collection.selection();

        for (var invalid : List.of(
                new AccessSources(null, List.of(), List.of(new PersonAccessSource(" ", null, "read"))),
                new AccessSources(null, List.of(), List.of(new PersonAccessSource("ada", "g1", "read"))),
                new AccessSources(null, List.of(WRITERS, WRITERS), List.of()),
                new AccessSources(
                        null,
                        List.of(WRITERS),
                        List.of(
                                new PersonAccessSource("ada", "g1", "read"),
                                new PersonAccessSource("ada", "g1", "read_write")))))
            assertThatThrownBy(() -> collection.recordAccessSources(listed, invalid, AT))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThat(collection.getAccessSources()).isNull();
    }
}
