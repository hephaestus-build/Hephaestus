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
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.interceptor.DefaultTransactionAttribute;
import org.springframework.transaction.interceptor.NameMatchTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

class ProductItemQueryTest extends BaseUnitTest {
    final WorkItems rows = mock(WorkItems.class);
    final ItemSource source = mock(ItemSource.class);
    final ProductItemQuery query = queryFor(source);

    private ProductItemQuery queryFor(ItemSource reader) {
        return new ProductItemQuery(
                rows,
                List.of(reader),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                new JsonMapper(),
                List.of(),
                mock(ReviewWriters.class));
    }

    @Test
    void shouldPinTheEventVersionThroughTheTransactionalSourceBean() throws SQLException {
        var database = mock(DataSource.class);
        when(database.getConnection()).thenReturn(mock(Connection.class));
        var attributes = new NameMatchTransactionAttributeSource();
        attributes.addTransactionalMethod("pin", new DefaultTransactionAttribute());
        var transactions = new TransactionInterceptor();
        transactions.setTransactionManager(new DataSourceTransactionManager(database));
        transactions.setTransactionAttributeSource(attributes);
        var proxy = new ProxyFactory(source);
        proxy.addAdvice(transactions);
        var reader = (ItemSource) proxy.getProxy();
        var item = new ItemRef(1, 2, new ItemKind("outline.document"), null);
        var version = new ItemVersion("42", null);
        var pinned = mock(ItemSnapshot.class);
        when(source.supports(item)).thenReturn(true);
        when(source.pin(item, version)).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            return pinned;
        });

        assertThat(queryFor(reader).pinOccasion(item, version, UUID.randomUUID()))
                .isSameAs(pinned);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"github.issue", "github.pull_request"})
    void shouldReadTheStoredVersionOfIssueAndPullRequestWork(String kind) {
        var item = stored(kind, null);
        when(source.currentVersion(item)).thenReturn(Optional.of(new ItemVersion("opaque-stored-version", null)));

        assertThat(query.currentWorkVersion(1, 2))
                .isEqualTo(new ProductItemQuery.CurrentWorkVersion.Known("opaque-stored-version"));
        verify(source, never()).pin(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"github.repository", "github.pull_request_review", "slack.thread", "outline.document"})
    void shouldNotReadTheSourceWhenTheKindHasNoComparableWorkVersion(String kind) {
        stored(kind, null);

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
        verifyNoInteractions(source);
    }

    @Test
    void shouldNotReadTheSourceWhenTheItemWasRemoved() {
        stored("github.pull_request", Instant.parse("2026-10-20T10:00:00Z"));

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Removed.INSTANCE);
        verifyNoInteractions(source);
    }

    @Test
    void shouldBeUnknownWhenTheSourceHasNoCurrentWork() {
        var item = stored("github.issue", null);
        when(source.currentVersion(item)).thenReturn(Optional.empty());

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"SOURCE_NOT_READY", "VERSION_UNAVAILABLE", "ITEM_NOT_VISIBLE", "ITEM_REMOVED", "CONSENT_WITHHELD"})
    void shouldBeUnknownWhenTheSourceCannotShowItsWork(ItemCaptureCode code) {
        var item = stored("github.pull_request", null);
        when(source.currentVersion(item)).thenThrow(new ItemCaptureException(code, "Unavailable"));

        assertThat(query.currentWorkVersion(1, 2)).isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
    }

    @Test
    void shouldAskOnlyTheSourceOfTheItemWhetherItsToolRefusesTheServer() {
        var item = new ItemRef(1, 2, new ItemKind("slack.thread"), null);
        when(source.refusedForNow(item)).thenReturn(true);
        assertThat(query.refusedForNow(item)).isFalse();

        when(source.supports(item)).thenReturn(true);

        assertThat(query.refusedForNow(item)).isTrue();
    }

    @Test
    void shouldPropagateACaptureFailure() {
        var item = stored("github.pull_request", null);
        var failure = new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "Failed");
        when(source.currentVersion(item)).thenThrow(failure);

        assertThatThrownBy(() -> query.currentWorkVersion(1, 2)).isSameAs(failure);
    }

    @Test
    void shouldRefuseAnItemOutsideTheWorkspaceWithoutReadingTheSource() {
        when(rows.items(1, Set.of(2L))).thenReturn(List.of());

        assertThatThrownBy(() -> query.currentWorkVersion(1, 2)).isInstanceOf(NoSuchElementException.class);
        verifyNoInteractions(source);
    }

    @Test
    void shouldCompareThePinnedRevisionWithTheWholeCurrentVersionWithoutReadingContent() {
        var item = new ItemRef(1, 2, new ItemKind("example.file"), 3L);
        var version = new ItemVersion("41", "first");
        var pinned = new ItemSnapshot(
                item,
                version,
                null,
                Map.of(),
                List.of(),
                new ItemLabel(2, "File", "File", "file", null, null, null, null));
        var kinds = Set.of(new SourceKind("example.pages"), new SourceKind("example.text"));
        var queued = query.queued(pinned, kinds, null);
        assertThat(queued.keySet()).isEqualTo(kinds);
        verifyNoInteractions(source);
        when(source.supports(item)).thenReturn(true);
        when(source.currentVersion(item))
                .thenReturn(Optional.of(version))
                .thenReturn(Optional.of(new ItemVersion("41", "second")))
                .thenReturn(Optional.of(new ItemVersion("42", "first")))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Hidden"));
        assertThat(query.read(item, kinds, null, null).fingerprints()).isEqualTo(queued);
        assertThat(query.read(item, kinds, null, null).fingerprints()).isNotEqualTo(queued);
        assertThat(query.read(item, kinds, null, null).fingerprints()).isNotEqualTo(queued);
        assertThat(query.read(item, kinds, null, null).unreadReason()).isEqualTo("NO_CURRENT_WORK");
        verify(source, never()).capture(any(), any());
    }

    @Test
    void shouldSayThatTheWorkIsGoneWhenASubmittedVersionEndsBetweenItsPinAndItsCapture() {
        var item = new ItemRef(1, 2, new ItemKind("design.board"), null);
        var version = new ItemVersion(UUID.randomUUID().toString(), null);
        var pinned = new ItemSnapshot(
                item,
                version,
                null,
                Map.of(),
                List.of(),
                new ItemLabel(2, "Captured board", "Captured board", "board", null, null, null, null));
        when(source.supports(item)).thenReturn(true);
        when(source.pin(item, version)).thenReturn(pinned);
        when(source.capture(eq(pinned), any()))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Ended"));

        assertThat(query.read(item, Set.of(new SourceKind("design.work.elements")), null, version))
                .isEqualTo(new ProductItemQuery.FingerprintRead(Map.of(), "NO_CURRENT_WORK"));
    }

    // The source first reports support when the caller reads the stored item.
    private ItemRef stored(String kind, @Nullable Instant removedAt) {
        var row = new WorkItems.Stored(2, kind, removedAt, null, null, null);
        when(rows.items(1, Set.of(2L))).thenReturn(List.of(row));
        lenient().when(source.supports(any())).thenReturn(true);
        return new ItemRef(1, 2, new ItemKind(kind), null);
    }
}
