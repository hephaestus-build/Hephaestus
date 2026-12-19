package de.tum.cit.aet.hephaestus.integration.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemListRequest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ListedItem;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.data.projection.SpelAwareProxyProjectionFactory;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

class ScmWorkItemListerTest extends BaseUnitTest {
    @Test
    void shouldRetainMembershipAndVersionsEstablishedByTheFirstPage() {
        var sources = mock(ScmItemService.class);
        var writer = mock(ItemIndexService.class);
        var queries = mock(ScmItemQueryRepository.class);
        var root = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 10L, null, null);
        var commit = new ItemVersion("a".repeat(40), null);
        var revision = new AtomicReference<>("before");
        when(sources.pin(any(), nullable(ItemVersion.class))).thenAnswer(call -> {
            ItemRef item = call.getArgument(0);
            var version = item.kind().equals(ScmItemEvents.REPOSITORY)
                    ? commit
                    : new ItemVersion(revision.get() + ":" + item.sourceId(), null);
            return ItemFixtures.snapshot(item, Map.of())
                    .version(version)
                    .integration(new IntegrationRef(IntegrationKind.GITHUB, 1, null))
                    .label(ItemFixtures.label()
                            .itemId(item.itemId())
                            .title("Work")
                            .noun("Issue")
                            .number(1)
                            .container("owner/repo")
                            .integration(IntegrationKind.GITHUB)
                            .build())
                    .build();
        });
        when(writer.upsert(any())).thenAnswer(call -> {
            ItemRegistration registration = call.getArgument(0);
            long sourceId = Objects.requireNonNull(registration.sourceId());
            return new ItemRef(
                    registration.workspaceId(),
                    sourceId + 100,
                    registration.kind(),
                    registration.sourceId(),
                    registration.parentId(),
                    null);
        });
        var projections = new SpelAwareProxyProjectionFactory();
        var rows = List.of(11L, 12L).stream()
                .map(id -> projections.createProjection(
                        ScmItemQueryRepository.WorkRow.class, Map.of("sourceId", id, "repositoryId", 10L)))
                .toList();
        when(queries.listWork(10, "ISSUE")).thenReturn(rows);
        when(queries.owners(List.of(11L, 12L), false)).thenReturn(rows);
        var lister = new ScmWorkItemLister(
                sources,
                new ScmWorkItemIndex(writer, queries),
                new ObjectMapper(),
                queries,
                mock(PlatformTransactionManager.class),
                mock(ScmWorkLookup.class));
        var first = lister.list(new ItemListRequest(root, commit, ScmItemEvents.ISSUE, null, 1));
        assertThat(first.complete()).isFalse();
        revision.set("after");
        var second = lister.list(new ItemListRequest(root, commit, ScmItemEvents.ISSUE, first.nextCursor(), 1));
        assertThat(second.complete()).isTrue();
        assertThat(second.items()).singleElement().satisfies(item -> {
            assertThat(item.item().sourceId()).isEqualTo(12L);
            assertThat(item.version().value()).isEqualTo("before:12");
        });
        var foreign = new ItemRef(3, root.itemId(), root.kind(), root.sourceId(), null, null);
        assertThatThrownBy(() ->
                        lister.list(new ItemListRequest(foreign, commit, ScmItemEvents.ISSUE, first.nextCursor(), 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("another pinned listing");
    }
    /** A review whose GitLab reviewer was erased is nobody's work: the first page neither registers nor lists it (#6209). */
    @Test
    void shouldListNoReviewWhoseReviewerWasErasedOnTheFirstPage() {
        var sources = mock(ScmItemService.class);
        var writer = mock(ItemIndexService.class);
        var queries = mock(ScmItemQueryRepository.class);
        var workLookup = mock(ScmWorkLookup.class);
        var root = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 10L, null, null);
        var commit = new ItemVersion("a".repeat(40), null);
        when(sources.pin(any(), nullable(ItemVersion.class))).thenAnswer(call -> {
            ItemRef item = call.getArgument(0);
            return ItemFixtures.snapshot(item, Map.of())
                    .version(item.kind().equals(ScmItemEvents.REPOSITORY) ? commit : new ItemVersion("v", null))
                    .integration(new IntegrationRef(IntegrationKind.GITLAB, 1, null))
                    .label(ItemFixtures.label()
                            .itemId(item.itemId())
                            .title("Review")
                            .noun("Review")
                            .number(1)
                            .container("group/project")
                            .integration(IntegrationKind.GITLAB)
                            .build())
                    .build();
        });
        when(writer.upsert(any())).thenAnswer(call -> {
            ItemRegistration registration = call.getArgument(0);
            long sourceId = Objects.requireNonNull(registration.sourceId());
            return new ItemRef(
                    registration.workspaceId(),
                    sourceId + 100,
                    registration.kind(),
                    registration.sourceId(),
                    registration.parentId(),
                    null);
        });
        var projections = new SpelAwareProxyProjectionFactory();
        var rows = List.of(21L, 22L).stream()
                .map(id -> projections.createProjection(
                        ScmItemQueryRepository.WorkRow.class,
                        Map.of("sourceId", id, "parentSourceId", 300L, "repositoryId", 10L)))
                .toList();
        when(queries.listReviews(10)).thenReturn(rows);
        when(workLookup.unattributable(List.of(21L, 22L))).thenReturn(Set.of(22L));
        var lister = new ScmWorkItemLister(
                sources,
                new ScmWorkItemIndex(writer, queries),
                new ObjectMapper(),
                queries,
                mock(PlatformTransactionManager.class),
                workLookup);

        var page = lister.list(new ItemListRequest(root, commit, ScmItemEvents.PULL_REQUEST_REVIEW, null, 10));

        assertThat(page.items()).extracting(item -> item.item().sourceId()).containsExactly(21L);
    }

    /**
     * A review whose GitLab reviewer was erased after the listing began leaves a later page. The cursor still advances
     * over it, so the page holds fewer entries than its limit (#6209).
     */
    @Test
    void shouldDropAReviewWhoseReviewerWasErasedFromALaterPage() {
        var sources = mock(ScmItemService.class);
        var queries = mock(ScmItemQueryRepository.class);
        var workLookup = mock(ScmWorkLookup.class);
        var root = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 10L, null, null);
        var commit = new ItemVersion("a".repeat(40), null);
        var mapper = new ObjectMapper();
        var listed = List.of(21L, 22L, 23L).stream()
                .map(id -> new ListedItem(
                        new ItemRegistration(1, ScmItemEvents.PULL_REQUEST_REVIEW, id, 300L, null),
                        new ItemVersion("v" + id, null)))
                .toList();
        var projections = new SpelAwareProxyProjectionFactory();
        var owners = List.of(21L, 22L, 23L).stream()
                .map(id -> projections.createProjection(
                        ScmItemQueryRepository.WorkRow.class, Map.of("sourceId", id, "repositoryId", 10L)))
                .toList();
        when(queries.owners(List.of(21L, 22L, 23L), true)).thenReturn(owners);
        when(queries.reviewParents(any(Long.class), any(), any(Long.class))).thenReturn(List.of(300L));
        when(workLookup.unattributable(List.of(22L, 23L))).thenReturn(Set.of(22L));
        var cursor = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(mapper.writeValueAsBytes(new ScmWorkItemLister.Cursor(
                        1, 2, commit.value(), ScmItemEvents.PULL_REQUEST_REVIEW, 1, listed)));
        var lister = new ScmWorkItemLister(
                sources,
                new ScmWorkItemIndex(mock(ItemIndexService.class), queries),
                mapper,
                queries,
                mock(PlatformTransactionManager.class),
                workLookup);

        var page = lister.list(new ItemListRequest(root, commit, ScmItemEvents.PULL_REQUEST_REVIEW, cursor, 2));

        assertThat(page.complete()).isTrue();
        assertThat(page.items()).extracting(item -> item.item().sourceId()).containsExactly(23L);
    }
}
