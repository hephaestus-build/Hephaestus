package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopesFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ProductItemQueryTest extends BaseUnitTest {
    final ProductItemRepository rows = mock(ProductItemRepository.class);
    final ItemSource source = mock(ItemSource.class);
    final ProductItemQuery query = new ProductItemQuery(
            rows,
            List.of(source),
            List.of(),
            List.of(),
            List.of(),
            new JsonMapper(),
            List.of(),
            ScanScopesFixtures.repositories(),
            mock(ReviewWriters.class));

    @ParameterizedTest
    @ValueSource(strings = {"scm.issue", "scm.pull_request"})
    void shouldReadTheStoredVersionOfIssueAndPullRequestWork(String kind) {
        var item = stored(kind, null);
        when(source.currentVersion(item)).thenReturn(Optional.of(new ItemVersion("opaque-stored-version", null)));

        assertThat(query.currentWorkVersion(1, 2))
                .isEqualTo(new ProductItemQuery.CurrentWorkVersion.Known("opaque-stored-version"));
        verify(source, never()).pin(any(), any());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"scm.repository", "scm.file", "scm.pull_request_review", "slack.thread", "outline.document"})
    void shouldNotReadTheSourceWhenTheKindHasNoComparableWorkVersion(String kind) {
        stored(kind, null);

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
        verifyNoInteractions(source);
    }

    @Test
    void shouldNotReadTheSourceWhenTheItemWasRemoved() {
        stored("scm.pull_request", Instant.parse("2026-10-20T10:00:00Z"));

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Removed.INSTANCE);
        verifyNoInteractions(source);
    }

    @Test
    void shouldBeUnknownWhenTheSourceHasNoCurrentWork() {
        var item = stored("scm.issue", null);
        when(source.currentVersion(item)).thenReturn(Optional.empty());

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"SOURCE_NOT_READY", "VERSION_UNAVAILABLE", "ITEM_NOT_VISIBLE", "ITEM_REMOVED", "CONSENT_WITHHELD"})
    void shouldBeUnknownWhenTheSourceCannotShowItsWork(ItemCaptureCode code) {
        var item = stored("scm.pull_request", null);
        when(source.currentVersion(item)).thenThrow(new ItemCaptureException(code, "Unavailable"));

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
    }

    @Test
    void shouldAskOnlyTheSourceOfTheItemWhetherItsToolRefusesTheServer() {
        var item = new ItemRef(1, 2, new ItemKind("slack.thread"), 3L, null, null);
        when(source.refusedForNow(item)).thenReturn(true);
        assertThat(query.refusedForNow(item)).isFalse();

        when(source.supports(item)).thenReturn(true);

        assertThat(query.refusedForNow(item)).isTrue();
    }

    @Test
    void shouldPropagateACaptureFailure() {
        var item = stored("scm.pull_request", null);
        var failure = new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "Failed");
        when(source.currentVersion(item)).thenThrow(failure);

        assertThatThrownBy(() -> query.currentWorkVersion(1, 2)).isSameAs(failure);
    }

    @Test
    void shouldRefuseAnItemOutsideTheWorkspaceWithoutReadingTheSource() {
        when(rows.items(1, List.of(2L))).thenReturn(List.of());

        assertThatThrownBy(() -> query.currentWorkVersion(1, 2)).isInstanceOf(NoSuchElementException.class);
        verifyNoInteractions(source);
    }

    @Test
    void shouldSayThatTheWorkIsGoneWhenASubmittedVersionEndsBetweenItsPinAndItsCapture() {
        var item = new ItemRef(1, 2, new ItemKind("team.board"), 3L, null, null);
        var version = new ItemVersion(UUID.randomUUID().toString(), null);
        var pinned = new ItemSnapshot(
                item,
                version,
                null,
                Map.of(),
                List.of(),
                new ItemLabel(2, "Team board", "Team board", "board", null, null, null, null));
        when(source.supports(item)).thenReturn(true);
        when(source.pin(item, version)).thenReturn(pinned);
        when(source.capture(eq(pinned), any()))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Ended"));

        assertThat(query.read(item, Set.of(new SourceKind("team.work.elements")), null, version))
                .isEqualTo(new ProductItemQuery.FingerprintRead(Map.of(), "NO_CURRENT_WORK"));
    }

    /** Item 2 of workspace 1, stored with {@code kind}; the source supports it when it is read. */
    private ItemRef stored(String kind, @Nullable Instant removedAt) {
        var row = new ProductItemRepository.ItemRow() {
            @Override
            public long getId() {
                return 2;
            }

            @Override
            public String getKind() {
                return kind;
            }

            @Override
            public @Nullable Long getSourceId() {
                return 3L;
            }

            @Override
            public @Nullable Long getParentId() {
                return null;
            }

            @Override
            public @Nullable String getPath() {
                return null;
            }

            @Override
            public @Nullable Instant getRemovedAt() {
                return removedAt;
            }
        };
        when(rows.items(1, List.of(2L))).thenReturn(List.of(row));
        lenient().when(source.supports(any())).thenReturn(true);
        return new ItemRef(1, 2, new ItemKind(kind), 3L, null, null);
    }
}
