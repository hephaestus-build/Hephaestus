package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkReadAccessTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long READER = 7;
    private static final long OTHER_READER = 8;
    private static final long REPOSITORY = 500;
    private static final long REPOSITORY_ITEM = 50;
    private static final long PULL_REQUEST = 51;

    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ScanScopes scopes = mock(ScanScopes.class);
    private final RepositoryReadAccess repositories = mock(RepositoryReadAccess.class);
    private final WorkReadAccess access = new WorkReadAccess(items, scopes, repositories);

    @BeforeEach
    void setUp() {
        when(items.findAlsoRemoved(eq(WORKSPACE), anyLong())).thenReturn(Optional.empty());
        when(scopes.contains(new ItemKind("scm.repository"))).thenReturn(true);
        item(REPOSITORY_ITEM, "scm.repository", REPOSITORY, null);
        when(repositories.confirmedForAll(eq(WORKSPACE), any(), any())).thenReturn(Set.of());
    }

    @Test
    void shouldAskForTheRepositoryThatHoldsThePullRequest() {
        item(PULL_REQUEST, "scm.pull_request", 9, REPOSITORY_ITEM);

        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isFalse();

        when(repositories.confirmedForAll(eq(WORKSPACE), eq(Set.of(REPOSITORY)), any()))
                .thenAnswer(
                        call -> call.<Supplier<List<Long>>>getArgument(2).get().equals(List.of(READER))
                                ? Set.of(REPOSITORY)
                                : Set.of());
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isTrue();
        assertThat(access.permits(WORKSPACE, REPOSITORY_ITEM, READER)).isTrue();
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, OTHER_READER)).isFalse();
    }

    @Test
    void shouldRefuseAPullRequestWithoutAKnownRepositoryAndUnknownWork() {
        item(PULL_REQUEST, "scm.pull_request", 9, null);

        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isFalse();
        assertThat(access.permits(WORKSPACE, 99, READER)).isFalse();
    }

    @Test
    void shouldRefuseWorkThatNoRepositoryHolds() {
        item(60, "docs.document", 3, null);

        assertThat(access.permits(WORKSPACE, 60, READER)).isFalse();
    }

    private void item(long id, String kind, long source, @Nullable Long parent) {
        when(items.findAlsoRemoved(WORKSPACE, id))
                .thenReturn(Optional.of(new ItemRef(WORKSPACE, id, new ItemKind(kind), source, parent, null)));
    }
}
