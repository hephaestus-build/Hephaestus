package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.EnumSet;
import java.util.List;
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

        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(new Source(7, REPOSITORY), Feature.ALL));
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
        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(new Source(22, REPOSITORY), Feature.ALL));
        assertThat(access.permits(WORKSPACE, PULL_REQUEST, READER)).isFalse();
        assertThat(access.readable(WORKSPACE, ids, READER)).isEmpty();

        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(new Source(23, REPOSITORY), Feature.ALL));
        assertThat(access.readable(WORKSPACE, ids, READER)).containsExactlyInAnyOrderElementsOf(ids);
    }

    @Test
    void shouldRejectACycleAndAParentFromAnotherImport() {
        item(PULL_REQUEST, "scm.pull_request", 9, REPOSITORY_ITEM);
        when(repositories.features(WORKSPACE, READER))
                .thenReturn(Map.of(new Source(7, REPOSITORY), Feature.ALL, new Source(22, REPOSITORY), Feature.ALL));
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

    @Test
    void shouldUseTheSameImportAndKindForCasesAndResults() {
        var root =
                new ItemRef(WORKSPACE, REPOSITORY_ITEM, new ItemKind("scm.repository"), REPOSITORY, null, 7L, "gitlab");
        var issue = new ItemRef(WORKSPACE, 52, new ItemKind("scm.issue"), 11L, REPOSITORY_ITEM, 7L, "gitlab");
        var pull = new ItemRef(
                WORKSPACE, PULL_REQUEST, new ItemKind("scm.pull_request"), 12L, REPOSITORY_ITEM, 7L, "gitlab");
        var ids = Set.of(REPOSITORY_ITEM, PULL_REQUEST, 52L);
        when(items.findAll(WORKSPACE, ids)).thenReturn(Map.of(REPOSITORY_ITEM, root, PULL_REQUEST, pull, 52L, issue));
        var cases = new CaseRepositoryAccess(repositories, mock(ProductReferenceQuery.class));
        for (var missing : Feature.values()) {
            var available = EnumSet.complementOf(EnumSet.of(missing));
            when(repositories.features(WORKSPACE, READER))
                    .thenReturn(Map.of(new Source(7, REPOSITORY), available, new Source(8, REPOSITORY), Feature.ALL));
            var linked = Set.of(new DiscussionEntries.Entry(DiscussionEntries.Kind.LINKED_ISSUE, 11L));
            assertThat(cases.confirms(pull, READER, Set.of(REPOSITORY), linked)).isFalse();
            var withoutEvidence = switch (missing) {
                case ISSUES -> Set.of(REPOSITORY_ITEM, PULL_REQUEST);
                case FILES -> Set.of(52L);
                case CHANGES -> Set.of(REPOSITORY_ITEM, 52L);
            };
            assertThat(access.readableAttempts(WORKSPACE, ids, READER)).isEqualTo(withoutEvidence);
            assertThat(access.readable(WORKSPACE, ids, READER))
                    .isEqualTo(missing == Feature.ISSUES ? Set.of(REPOSITORY_ITEM) : withoutEvidence);
            for (var ref : List.of(root, issue, pull))
                assertThat(cases.confirms(ref, READER, Set.of(REPOSITORY), Set.of()))
                        .isEqualTo(withoutEvidence.contains(ref.itemId()));
        }
    }

    private void item(long id, String kind, long source, @Nullable Long parent) {
        when(items.findAlsoRemoved(WORKSPACE, id))
                .thenReturn(Optional.of(new ItemRef(WORKSPACE, id, new ItemKind(kind), source, parent, 7L, "gitlab")));
    }
}
