package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.evidence.CopiedItems;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess.Reviewed;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.StaffAnswerAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

class WorkReadAccessTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long READER = 7;
    private static final long OTHER_READER = 8;
    private static final long REPOSITORY = 500;
    private static final long REPOSITORY_ITEM = 50;
    private static final long PULL_REQUEST = 51;

    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final RepositoryReadAccess repositories = mock(RepositoryReadAccess.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final WorkItems rows = mock(WorkItems.class);
    private final CopiedItems copied = mock(CopiedItems.class);
    private final PullRequestItemDescriptor change = new PullRequestItemDescriptor();
    private final ItemDescriptorRegistry descriptors = new ItemDescriptorRegistry(
            List.of(change, new IssueItemDescriptor(), new RepositoryItemDescriptor()), ToolManifests.all());
    private final MonitoredRepositoryQuery monitored = mock();
    private final WorkReadAccess access =
            new WorkReadAccess(items, repositories, descriptors, reviews, rows, copied, monitored);

    @BeforeEach
    void setUp() {
        when(items.findAlsoRemoved(eq(WORKSPACE), anyLong())).thenReturn(Optional.empty());
        when(rows.repositoryItemId(WORKSPACE, PULL_REQUEST)).thenReturn(REPOSITORY_ITEM);
        when(rows.repositoryItemId(WORKSPACE, REPOSITORY_ITEM)).thenReturn(REPOSITORY_ITEM);
        repository(new ItemRef(WORKSPACE, REPOSITORY_ITEM, new ItemKind("github.repository"), 7L));
    }

    @Test
    void shouldAskForTheRepositoryThatHoldsThePullRequest() {
        item(PULL_REQUEST, "github.pull_request");

        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .isFalse();

        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(new Source(7, REPOSITORY), Feature.ALL));
        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .isTrue();
        assertThat(access.permits(WORKSPACE, new Reviewed(null, REPOSITORY_ITEM), READER))
                .isTrue();
        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), OTHER_READER))
                .isFalse();
    }

    @Test
    void shouldAskForAGrantOnTheSameRepositoryFromAnyConnectionThatReadsIt() {
        var request = new ItemRef(WORKSPACE, PULL_REQUEST, new ItemKind("github.pull_request"), 23L);
        var repository = new ItemRef(WORKSPACE, REPOSITORY_ITEM, new ItemKind("github.repository"), 23L);
        when(items.findAlsoRemoved(WORKSPACE, PULL_REQUEST)).thenReturn(Optional.of(request));
        repository(repository);
        var ids = Set.of(PULL_REQUEST, REPOSITORY_ITEM);
        var reviews = Set.of(new Reviewed(null, PULL_REQUEST), new Reviewed(null, REPOSITORY_ITEM));
        batch(ids, Map.of(PULL_REQUEST, request, REPOSITORY_ITEM, repository));
        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(new Source(23, REPOSITORY_ITEM), Feature.ALL));
        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .isFalse();
        assertThat(access.readable(WORKSPACE, reviews, READER)).isEmpty();
        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(new Source(23, REPOSITORY + 1), Feature.ALL));
        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .as("the same connection, another repository")
                .isFalse();
        assertThat(access.readable(WORKSPACE, reviews, READER)).isEmpty();

        for (long connection : List.of(22L, 23L)) {
            when(repositories.features(WORKSPACE, READER))
                    .thenReturn(Map.of(new Source(connection, REPOSITORY), Feature.ALL));
            assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                    .isTrue();
            assertThat(access.readable(WORKSPACE, reviews, READER)).isEqualTo(reviews);
        }

        when(repositories.features(WORKSPACE, READER))
                .thenReturn(Map.of(
                        new Source(22, REPOSITORY),
                        Set.of(Feature.ISSUES),
                        new Source(23, REPOSITORY),
                        Set.of(Feature.CHANGES, Feature.FILES)));
        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .as("no single connection gives the change and its linked issues")
                .isFalse();
    }

    @Test
    void shouldRejectACycleAndAParentFromAnotherImport() {
        item(PULL_REQUEST, "github.pull_request");
        when(repositories.features(WORKSPACE, READER))
                .thenReturn(Map.of(new Source(7, REPOSITORY), Feature.ALL, new Source(22, REPOSITORY), Feature.ALL));
        repository(new ItemRef(WORKSPACE, REPOSITORY_ITEM, new ItemKind("github.repository"), 22L));
        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .isFalse();

        var cycle = new ItemRef(WORKSPACE, PULL_REQUEST, change.kind(), 7L);
        when(items.findAll(eq(WORKSPACE), eq(Set.of(PULL_REQUEST)), anyMap())).thenAnswer(call -> {
            Map<Long, Long> parents = call.getArgument(2);
            parents.put(PULL_REQUEST, PULL_REQUEST);
            return Map.of(PULL_REQUEST, cycle);
        });
        assertThat(access.readableAttempts(WORKSPACE, Set.of(PULL_REQUEST), READER))
                .isEmpty();
        when(rows.repositoryItemId(WORKSPACE, PULL_REQUEST)).thenReturn(null);
        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .isFalse();
    }

    @Test
    void shouldRefuseAPullRequestWithoutAKnownRepositoryAndUnknownWork() {
        item(PULL_REQUEST, "github.pull_request");

        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .isFalse();
        assertThat(access.permits(WORKSPACE, new Reviewed(null, 99), READER)).isFalse();
    }

    @Test
    void shouldRefuseWorkThatNoRepositoryHolds() {
        item(60, "outline.document");

        assertThat(access.permits(WORKSPACE, new Reviewed(null, 60), READER)).isFalse();
    }

    @Test
    void shouldRequireTheFeaturesOfTheAttemptAndItsEvidence() {
        var root = new ItemRef(WORKSPACE, REPOSITORY_ITEM, new ItemKind("github.repository"), 7L);
        var issue = new ItemRef(WORKSPACE, 52, new ItemKind("github.issue"), 7L);
        var pull = new ItemRef(WORKSPACE, PULL_REQUEST, new ItemKind("github.pull_request"), 7L);
        var ids = Set.of(REPOSITORY_ITEM, PULL_REQUEST, 52L);
        batch(ids, Map.of(REPOSITORY_ITEM, root, PULL_REQUEST, pull, 52L, issue));
        for (var missing : Feature.values()) {
            var available = EnumSet.complementOf(EnumSet.of(missing));
            when(repositories.features(WORKSPACE, READER))
                    .thenReturn(
                            Map.of(new Source(7, REPOSITORY), available, new Source(7, REPOSITORY + 1), Feature.ALL));
            var withoutEvidence = switch (missing) {
                case ISSUES -> Set.of(REPOSITORY_ITEM, PULL_REQUEST);
                case FILES -> Set.of(52L);
                case CHANGES -> Set.of(REPOSITORY_ITEM, 52L);
            };
            assertThat(access.readableAttempts(WORKSPACE, ids, READER)).isEqualTo(withoutEvidence);
            assertThat(access
                            .readable(
                                    WORKSPACE,
                                    ids.stream()
                                            .map(id -> new Reviewed(null, id))
                                            .collect(Collectors.toSet()),
                                    READER)
                            .stream()
                            .map(Reviewed::itemId)
                            .collect(Collectors.toSet()))
                    .isEqualTo(missing == Feature.ISSUES ? Set.of(REPOSITORY_ITEM) : withoutEvidence);
        }
    }

    @Test
    void shouldOpenOnlyTheReviewsWhoseCopyWasMadeWithoutAnIssueWhenIssuesAreOff() {
        var root = new ItemRef(WORKSPACE, REPOSITORY_ITEM, new ItemKind("github.repository"), 7L);
        var pull = new ItemRef(WORKSPACE, PULL_REQUEST, change.kind(), 7L);
        batch(Set.of(PULL_REQUEST), Map.of(PULL_REQUEST, pull));
        batch(Set.of(REPOSITORY_ITEM), Map.of(REPOSITORY_ITEM, root));
        item(PULL_REQUEST, "github.pull_request");
        var source = new Source(7, REPOSITORY);
        when(repositories.features(WORKSPACE, READER))
                .thenReturn(Map.of(source, Set.of(Feature.CHANGES, Feature.FILES)));
        var alone = UUID.randomUUID();
        var linked = UUID.randomUUID();
        var proven = new Reviewed(UUID.randomUUID(), PULL_REQUEST);
        var withIssue = new Reviewed(UUID.randomUUID(), PULL_REQUEST);
        var afterIssue = new Reviewed(UUID.randomUUID(), PULL_REQUEST);
        var afterUnknown = new Reviewed(UUID.randomUUID(), PULL_REQUEST);
        var otherWork = new Reviewed(UUID.randomUUID(), PULL_REQUEST);
        var copies = List.of(
                copy(proven, PULL_REQUEST, alone),
                copy(withIssue, PULL_REQUEST, linked),
                copy(afterIssue, PULL_REQUEST, alone),
                copy(afterIssue, PULL_REQUEST, linked),
                copy(afterUnknown, PULL_REQUEST, alone),
                copy(afterUnknown, PULL_REQUEST, null),
                copy(otherWork, REPOSITORY_ITEM, alone));
        when(reviews.readCopies(eq(WORKSPACE), anyCollection())).thenReturn(copies);
        when(rows.idsOfKinds(WORKSPACE, Set.of("github.issue"))).thenReturn(List.of(52L));
        when(copied.without(WORKSPACE, Set.of(alone, linked), List.of(52L))).thenReturn(Set.of(alone));
        var requested = Set.of(
                proven,
                withIssue,
                afterIssue,
                afterUnknown,
                otherWork,
                new Reviewed(null, PULL_REQUEST),
                new Reviewed(UUID.randomUUID(), PULL_REQUEST));

        assertThat(access.readable(WORKSPACE, requested, READER)).containsExactly(proven);
        assertThat(requested.stream().filter(request -> access.permits(WORKSPACE, request, READER)))
                .containsExactly(proven);

        // The proof replaces only the access to issues.
        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(source, Set.of(Feature.CHANGES)));
        assertThat(access.readable(WORKSPACE, requested, READER)).isEmpty();
    }

    private static ReviewRepository.ReadCopy copy(Reviewed review, long item, @Nullable UUID copy) {
        var row = mock(ReviewRepository.ReadCopy.class);
        when(row.getReviewId()).thenReturn(Objects.requireNonNull(review.reviewId()));
        when(row.getItemId()).thenReturn(item);
        when(row.getCopyId()).thenReturn(copy);
        return row;
    }

    @Test
    void shouldReturnTheSamePageWhenOnlyAnUnreadableReviewMatches() {
        var reviews = mock(ReviewQueries.class);
        var readers = mock(CheckReaders.class);
        var work = mock(WorkReadAccess.class);
        var answers = mock(StaffAnswerAccess.class);
        var open = mock(QuoteAccess.class);
        when(open.mayOpen(PULL_REQUEST)).thenReturn(true);
        when(answers.permitted(eq(WORKSPACE), eq(READER), any(), eq(open))).thenAnswer(call -> call.getArgument(2));
        when(readers.withQuotes(eq(WORKSPACE), eq(READER), any())).thenAnswer(call -> {
            Function<QuoteAccess, ReviewSignals.Page> read = call.getArgument(2);
            return read.apply(open);
        });
        var signals = new ReviewSignals(
                reviews, work, mock(CheckCommunicationRepository.class), readers, answers, mock(OwnerScope.class));
        var filters = new ReviewFilterParams(null, null, null, null, null, null, null, null, null);
        var hidden = new ReviewSignals.Attempt(
                UUID.randomUUID(), Instant.EPOCH, "COMPLETE", PULL_REQUEST, 1, 2, UUID.randomUUID(), "MET");
        var page = PageRequest.of(0, 10);
        for (var signal : List.of(ReviewSignals.Signal.MET, ReviewSignals.Signal.DISPUTED)) {
            var filter = new ReviewSignals.Filter(filters, signal, null);
            for (boolean daily : List.of(false, true)) {
                var reviewed = Set.of(new Reviewed(hidden.reviewId(), PULL_REQUEST));
                when(work.readable(WORKSPACE, reviewed, READER)).thenReturn(Set.of());
                when(reviews.attempts(WORKSPACE, filters, signal, null, PageRequest.of(0, 512)))
                        .thenReturn(List.of(hidden))
                        .thenReturn(List.of());
                var matched = signals.find(WORKSPACE, READER, filter, daily, page);
                var unmatched = signals.find(WORKSPACE, READER, filter, daily, page);
                assertThat(matched).as("%s daily=%s", signal, daily).isEqualTo(unmatched);
                when(work.readable(WORKSPACE, reviewed, READER)).thenReturn(reviewed);
                when(reviews.attempts(WORKSPACE, filters, signal, null, PageRequest.of(0, 512)))
                        .thenReturn(List.of(hidden));
                var visible = signals.find(WORKSPACE, READER, filter, daily, page);
                if (daily)
                    assertThat(visible.days())
                            .singleElement()
                            .satisfies(day -> assertThat(day.attempts()).isEqualTo(1));
                else
                    assertThat(visible.reviews())
                            .extracting(ReviewSignals.Match::reviewId)
                            .containsExactly(hidden.reviewId());
            }
        }
    }

    private void repository(ItemRef root) {
        when(items.findAlsoRemoved(WORKSPACE, REPOSITORY_ITEM)).thenReturn(Optional.of(root));
        when(items.find(WORKSPACE, REPOSITORY_ITEM)).thenReturn(Optional.of(root));
        when(monitored.repositoryIds(WORKSPACE, List.of(REPOSITORY_ITEM))).thenReturn(Map.of(root, REPOSITORY));
    }

    private void batch(Set<Long> ids, Map<Long, ItemRef> found) {
        when(items.findAll(eq(WORKSPACE), eq(ids), anyMap())).thenAnswer(call -> {
            Map<Long, Long> parents = call.getArgument(2);
            for (long id : ids) {
                if (id != REPOSITORY_ITEM) parents.put(id, REPOSITORY_ITEM);
            }
            return found;
        });
    }

    private void item(long id, String kind) {
        when(items.findAlsoRemoved(WORKSPACE, id))
                .thenReturn(Optional.of(new ItemRef(WORKSPACE, id, new ItemKind(kind), 7L)));
    }
}
