package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.AccessSources;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.GroupAccessSource;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.PersonAccessSource;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.workspaces.resource.VisibilityClass;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutlineCollectionTest {
    private static final Instant REQUESTED = Instant.parse("2026-12-29T01:00:00Z");

    @Test
    void shouldTrustOnlyTheTeamFromTheRequestUntilExpiry() {
        var collection = selected(1L);
        collection.recordTeamAccess(collection.selection(), REQUESTED, "read");

        assertThat(collection.getReaders().getProofReason()).isEqualTo(ProofReason.OPEN_TO_TEAM);
        var maxAge = Duration.ofDays(2);
        var expiry = REQUESTED.plus(maxAge);
        var readers = collection.getReaders();
        assertThat(readers.trustedClass(REQUESTED.minusNanos(1), maxAge)).isEqualTo(VisibilityClass.UNPROVEN);
        assertThat(readers.trustedClass(expiry.minusNanos(1), maxAge)).isEqualTo(VisibilityClass.PROVIDER_TEAM);
        assertThat(readers.trustedClass(expiry, maxAge)).isEqualTo(VisibilityClass.UNPROVEN);
        assertThat(readers.trustedClass(expiry.plusSeconds(1), maxAge)).isEqualTo(VisibilityClass.UNPROVEN);
        collection.recordTeamAccess(collection.selection(), expiry.plusSeconds(1), "read");
        assertThat(readers.trustedClass(expiry.plusSeconds(1), maxAge)).isEqualTo(VisibilityClass.PROVIDER_TEAM);
    }

    @Test
    void shouldWithdrawAccessInEitherOrderOfOverlappingAnswers() {
        var collection = selected(1L);
        var first = collection.selection();
        collection.recordTeamAccess(first, REQUESTED, "read");
        collection.recordTeamAccess(first, REQUESTED, null);
        assertThat(collection.getReaders().getReadersSyncedAt()).isNull();

        var second = collection.selection();
        collection.recordTeamAccess(second, REQUESTED, "unknown");
        collection.recordTeamAccess(second, REQUESTED.plusSeconds(1), "read");
        assertThat(collection.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
    }

    @Test
    void shouldRequireANewCatalogBeforeAnotherCredentialCanUseTheCollection() {
        var collection = selected(1L);
        collection.recordTeamAccess(collection.selection(), REQUESTED, "read");
        var listed = collection.selection();
        assertThat(collection.confirmReader(listed, "reader", 1, 2)).isTrue();
        assertThat(collection.confirmReader(listed, "other", 1, 2)).isFalse();
        assertThat(collection.confirmReader(listed, "reader", 1, 3)).isFalse();
        assertThat(collection.confirmReader(listed, "reader", 2, 2)).isFalse();
        collection.recordTeamAccess(listed, REQUESTED.plusSeconds(1), "read");
        assertThat(collection.confirmReader(collection.selection(), "other", 2, 3))
                .isTrue();
    }

    @Test
    void shouldRequireANewAnswerAfterPauseAndIgnoreRepliesForARemovedSelection() {
        var collection = selected(1L);
        collection.recordTeamAccess(collection.selection(), REQUESTED, "read");
        var request = collection.selection();
        assertThat(collection.confirmReader(request, " ", 1, 2)).isFalse();
        assertThat(collection.confirmReader(request, "x".repeat(65), 1, 2)).isFalse();
        assertThat(collection.confirmReader(request, "owner", 1, 2)).isTrue();
        assertThat(collection.getReaderSubject()).isEqualTo("owner");
        collection.setState(MirrorState.PAUSED);
        assertThat(collection.getReaderSubject()).isNull();
        assertThat(collection.confirmReader(request, "owner", 1, 2)).isFalse();
        assertThat(collection.getReaders().getReadersSyncedAt()).isNull();
        collection.recordTeamAccess(collection.selection(), REQUESTED, "read");
        assertThat(collection.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
        collection.setState(MirrorState.ENABLED);
        assertThat(collection.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
        collection.recordTeamAccess(request, REQUESTED, "read");
        assertThat(collection.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);

        var replacement = selected(2L);
        replacement.recordTeamAccess(request, REQUESTED, "read");
        assertThat(replacement.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
        replacement.recordTeamAccess(replacement.selection(), REQUESTED, "read_write");
        assertThat(replacement.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.PROVIDER_TEAM);
        assertThat(replacement.confirmReader(request, "owner", 1, 2)).isFalse();
        replacement.setState(MirrorState.DELETED);
        assertThat(replacement.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
        var selectedAgain = selected(3L);
        selectedAgain.recordTeamAccess(replacement.selection(), REQUESTED, "read");
        assertThat(selectedAgain.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
    }

    private static OutlineCollection selected(long id) {
        var collection = new OutlineCollection();
        collection.setId(id);
        collection.setCollectionId("handbook");
        return collection;
    }

    private static final Instant AT = Instant.parse("2026-12-31T00:00:00Z");
    private static final GroupAccessSource WRITERS = new GroupAccessSource("g1", "Writers", "read");
    private static final AccessSources LISTED = new AccessSources(
            "read",
            List.of(WRITERS),
            List.of(
                    new PersonAccessSource("ada", null, "read_write"),
                    new PersonAccessSource("ada", "g1", "read"),
                    new PersonAccessSource("bob", "g1", "read")));

    @Test
    void shouldKeepAListOnlyForTheSelectionThatWasListedAndWhileItIsEnabled() {
        var collection = selected(7);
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
        var collection = selected(7);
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
