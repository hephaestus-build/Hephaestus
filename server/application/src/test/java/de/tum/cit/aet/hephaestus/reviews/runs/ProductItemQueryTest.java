package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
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

class ProductItemQueryTest extends BaseUnitTest {
    final ItemDescriptorRegistry descriptors = mock();
    final WorkItems rows = mock(WorkItems.class);
    final WorkPins source = mock(WorkPins.class);
    final ItemReaders readers = mock();
    final WorkRead<?, ?, ?> integration = mock();
    final ProductItemQuery query = queryFor(source);

    private ProductItemQuery queryFor(WorkPins reader) {
        StoredWorkReads stored = mock();
        lenient()
                .when(stored.pins(any()))
                .thenAnswer(call -> Optional.of(reader).filter(pin -> pin.supports(call.getArgument(0))));
        lenient()
                .when(stored.reader(any(ItemRef.class)))
                .thenAnswer(call -> Optional.of(integration).filter(read -> reader.supports(call.getArgument(0))));
        return new ProductItemQuery(rows, stored, readers, descriptors, mock(ReviewWriters.class));
    }

    @Test
    void overlappingConnectionsCanReadTheSameItemButDifferentItemsAreAmbiguous() {
        var url = "https://gitlab.example.test/group/project/-/merge_requests/3";
        var link = URI.create(url);
        PartReads<?> first = mock();
        PartReads<?> second = mock();
        when(readers.active(4)).thenReturn(Map.of(8L, "gitlab", 9L, "gitlab"));
        when(readers.bind(4, 8, 0, ItemReaders.Purpose.WORK)).thenReturn(first);
        when(readers.bind(4, 9, 0, ItemReaders.Purpose.WORK)).thenReturn(second);
        when(source.supports(any())).thenReturn(true);
        var target = new ItemRef(4, 45, new ItemKind(ItemKind.GITLAB_MERGE_REQUEST), 9L);
        when(second.match(link)).thenReturn(mergeRequest("45"));
        assertThat(query.atUrl(4, url)).contains(target);
        assertThat(query.atUrl(4, url, "8")).isEmpty();
        when(first.match(link)).thenReturn(mergeRequest("45"));
        assertThat(query.atUrl(4, url)).contains(new ItemRef(4, 45, target.kind(), 8L));
        when(source.pin(new ItemRef(4, 45, target.kind(), 8L), null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Not read any more"));
        assertThat(query.atUrl(4, url))
                .as("the other connection still reads the item")
                .contains(target);
        assertThat(query.atUrl(4, url, "8")).isEmpty();
        doThrow(new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Away"))
                .when(source)
                .pin(new ItemRef(4, 45, target.kind(), 8L), null);
        assertThat(query.atUrl(4, url))
                .as("the other connection answers while the first tool is away")
                .contains(target);
        assertThat(query.atUrl(4, url, "8"))
                .as("an answer of its own would say that the work exists")
                .isEmpty();
        when(first.match(link)).thenReturn(mergeRequest("46"));
        assertThat(query.atUrl(4, url)).isEmpty();
        assertThat(query.atUrl(4, url, "9")).contains(target);
        when(first.match(link)).thenThrow(new SecurityException());
        assertThat(query.atUrl(4, url)).contains(target);
        when(source.pin(target, null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "Withheld"));
        assertThat(query.atUrl(4, url)).isEmpty();
    }

    @Test
    void shouldRefuseEachAddressOfAToolThatIsAwayWhetherTheWorkExistsOrNot() {
        var known = "https://gitlab.example.test/group/project/-/merge_requests/3";
        var unknown = "https://gitlab.example.test/group/project/-/merge_requests/4";
        PartReads<?> reader = mock(PartReads.class);
        when(readers.active(4)).thenReturn(Map.of(9L, "gitlab"));
        when(readers.bind(4, 9, 0, ItemReaders.Purpose.WORK)).thenReturn(reader);
        when(reader.match(URI.create(known))).thenReturn(mergeRequest("45"));
        when(reader.match(URI.create(unknown))).thenReturn(Optional.empty());
        when(source.supports(any())).thenReturn(true);
        var target = new ItemRef(4, 45, new ItemKind(ItemKind.GITLAB_MERGE_REQUEST), 9L);
        when(source.pin(target, null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Not read any more"));
        for (var url : List.of(known, unknown)) {
            when(readers.away(4, URI.create(url))).thenReturn(Map.of());
            assertThat(query.atUrl(4, url)).isEmpty();
            when(readers.away(4, URI.create(url))).thenReturn(Map.of(8L, "gitlab"));
            assertThatThrownBy(() -> query.atUrl(4, url))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            away -> assertThat(away.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
            assertThat(query.atUrl(4, url, "9"))
                    .as("the named connection is not the one that is away")
                    .isEmpty();
            when(readers.away(4, URI.create(url))).thenReturn(Map.of(8L, "outline"));
            assertThat(query.atUrl(4, url)).isEmpty();
        }
    }

    private static Optional<ItemContent.Target> mergeRequest(String item) {
        var address = new ItemParts.Address(
                ItemKind.GITLAB_MERGE_REQUEST, item, "description", Optional.empty(), Optional.empty());
        return Optional.of(new ItemContent.Target(address, Optional.empty()));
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
        var reader = (WorkPins) proxy.getProxy();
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
    void aPullRequestTracksTheHeadAndLeavesDescriptionChangesToTheActualReads() {
        var item = new ItemRef(1, 2, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), 3L);
        var base = "a".repeat(40);
        var head = "b".repeat(40);
        var version = ScmVersion.pullRequest(base, head, "title", "before");
        when(descriptors.require(item.kind())).thenReturn(new PullRequestItemDescriptor());
        when(source.supports(item)).thenReturn(true);
        when(source.currentVersion(item))
                .thenReturn(Optional.of(ScmVersion.pullRequest(base, head, "title", "after")))
                .thenReturn(Optional.of(ScmVersion.pullRequest(base, "c".repeat(40), "title", "after")))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Hidden"));
        assertThat(query.compareRevision(item, version)).isEqualTo(Currentness.CURRENT);
        assertThat(query.compareRevision(item, version)).isEqualTo(Currentness.STALE);
        assertThat(query.compareRevision(item, version)).isEqualTo(Currentness.UNVERIFIABLE);
        verify(source, never()).pin(any(), any());
    }

    @Test
    void aMissingStoredVersionDoesNotStartANewCapture() {
        var item = new ItemRef(1, 2, new ItemKind("figma.file"), 3L);
        when(source.supports(item)).thenReturn(true);
        when(source.currentVersion(item)).thenReturn(Optional.empty());
        assertThat(query.compareRevision(item, new ItemVersion("file-1", null))).isEqualTo(Currentness.UNVERIFIABLE);
        verify(source, never()).pin(any(), any());
    }

    @Test
    void aSubmittedBoardIsComparedWithTheSubmissionItNames() {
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
        when(source.pin(item, version))
                .thenReturn(pinned)
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Ended"));
        assertThat(query.compareRevision(item, version)).isEqualTo(Currentness.CURRENT);
        assertThat(query.compareRevision(item, version)).isEqualTo(Currentness.STALE);
        verify(source, never()).currentVersion(any());
    }

    // The source first reports support when the caller reads the stored item.
    private ItemRef stored(String kind, @Nullable Instant removedAt) {
        var row = new WorkItems.Stored(2, kind, removedAt, null, null, null);
        when(rows.items(1, Set.of(2L))).thenReturn(List.of(row));
        lenient().when(source.supports(any())).thenReturn(true);
        return new ItemRef(1, 2, new ItemKind(kind), null);
    }
}
