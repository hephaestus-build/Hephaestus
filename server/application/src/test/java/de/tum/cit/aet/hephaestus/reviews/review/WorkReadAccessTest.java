package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
    private final RepositoryReadAccess repositories = mock(RepositoryReadAccess.class);
    private final WorkReadAccess access = new WorkReadAccess(items, repositories);

    @BeforeEach
    void setUp() {
        when(items.findAlsoRemoved(eq(WORKSPACE), anyLong())).thenReturn(Optional.empty());
        item(REPOSITORY_ITEM, "scm.repository", REPOSITORY, null);
    }

    @Test
    void shouldAskForTheRepositoryThatHoldsThePullRequest() {
        item(PULL_REQUEST, "scm.pull_request", 9, REPOSITORY_ITEM);

        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isFalse();

        when(repositories.proof(WORKSPACE, 23L, REPOSITORY, READER))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(Instant.MAX, "monitor")));
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isTrue();
        assertThat(access.permits(WORKSPACE, REPOSITORY_ITEM, READER)).isTrue();
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, OTHER_READER)).isFalse();
    }

    @Test
    void shouldRequireTheGrantOnTheConnectionThatImportedTheWork() {
        var request = new ItemRef(
                WORKSPACE, PULL_REQUEST, new ItemKind("scm.pull_request"), 9L, REPOSITORY_ITEM, 23L, "github");
        var repository = new ItemRef(
                WORKSPACE, REPOSITORY_ITEM, new ItemKind("scm.repository"), REPOSITORY, null, 23L, "github");
        when(items.findAlsoRemoved(WORKSPACE, PULL_REQUEST)).thenReturn(Optional.of(request));
        when(items.findAlsoRemoved(WORKSPACE, REPOSITORY_ITEM)).thenReturn(Optional.of(repository));
        var ids = Set.of(PULL_REQUEST, REPOSITORY_ITEM);
        when(items.findAll(WORKSPACE, ids)).thenReturn(Map.of(PULL_REQUEST, request, REPOSITORY_ITEM, repository));
        when(repositories.confirmedByConnection(WORKSPACE, READER)).thenReturn(Map.of(22L, Set.of(REPOSITORY)));
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isFalse();
        assertThat(access.readable(WORKSPACE, ids, READER)).isEmpty();

        when(repositories.confirmedByConnection(WORKSPACE, READER)).thenReturn(Map.of(23L, Set.of(REPOSITORY)));
        assertThat(access.readable(WORKSPACE, ids, READER)).containsExactlyInAnyOrderElementsOf(ids);
    }

    @Test
    void shouldRejectACycleAndAParentFromAnotherImport() {
        item(PULL_REQUEST, "scm.pull_request", 9, REPOSITORY_ITEM);
        when(repositories.proof(WORKSPACE, 22L, REPOSITORY, READER))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(Instant.MAX, "monitor")));
        when(items.findAlsoRemoved(WORKSPACE, REPOSITORY_ITEM))
                .thenReturn(Optional.of(new ItemRef(
                        WORKSPACE, REPOSITORY_ITEM, new ItemKind("scm.repository"), REPOSITORY, null, 22L, "github")));
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isFalse();

        item(REPOSITORY_ITEM, "scm.pull_request_review", 10, PULL_REQUEST);
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isFalse();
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
                .thenReturn(Optional.of(new ItemRef(WORKSPACE, id, new ItemKind(kind), source, parent, 23L, "github")));
    }
}
