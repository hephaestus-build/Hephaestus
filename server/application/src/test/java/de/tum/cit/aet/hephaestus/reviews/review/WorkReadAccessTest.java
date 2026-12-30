package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess.Reviewed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAnswers;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.json.JsonMapper;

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
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final PullRequestItemDescriptor change = new PullRequestItemDescriptor();
    private final ItemDescriptorRegistry descriptors =
            new ItemDescriptorRegistry(List.of(change, new IssueItemDescriptor(), new RepositoryItemDescriptor()));
    private final WorkReadAccess access = new WorkReadAccess(items, scopes, repositories, descriptors, jobs, mapper);

    @BeforeEach
    void setUp() {
        when(items.findAlsoRemoved(eq(WORKSPACE), anyLong())).thenReturn(Optional.empty());
        when(scopes.contains(new ItemKind("scm.repository"))).thenReturn(true);
        item(REPOSITORY_ITEM, "scm.repository", REPOSITORY, null);
    }

    @Test
    void shouldAskForTheRepositoryThatHoldsThePullRequest() {
        item(PULL_REQUEST, "scm.pull_request", 9, REPOSITORY_ITEM);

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
    void shouldRefuseAPullRequestWithoutAKnownRepositoryAndUnknownWork() {
        item(PULL_REQUEST, "scm.pull_request", 9, null);

        assertThat(access.permits(WORKSPACE, new Reviewed(null, PULL_REQUEST), READER))
                .isFalse();
        assertThat(access.permits(WORKSPACE, new Reviewed(null, 99), READER)).isFalse();
    }

    @Test
    void shouldRefuseWorkThatNoRepositoryHolds() {
        item(60, "docs.document", 3, null);

        assertThat(access.permits(WORKSPACE, new Reviewed(null, 60), READER)).isFalse();
    }

    @Test
    void shouldUseTheSameImportAndKindForCasesAndResults() {
        var root = new ItemRef(
                WORKSPACE, REPOSITORY_ITEM, new ItemKind("scm.repository"), REPOSITORY, null, null, 7L, "gitlab");
        var issue = new ItemRef(WORKSPACE, 52, new ItemKind("scm.issue"), 11L, REPOSITORY_ITEM, null, 7L, "gitlab");
        var pull = new ItemRef(
                WORKSPACE, PULL_REQUEST, new ItemKind("scm.pull_request"), 12L, REPOSITORY_ITEM, null, 7L, "gitlab");
        var ids = Set.of(REPOSITORY_ITEM, PULL_REQUEST, 52L);
        when(items.findAll(WORKSPACE, ids)).thenReturn(Map.of(REPOSITORY_ITEM, root, PULL_REQUEST, pull, 52L, issue));
        var cases = new CaseRepositoryAccess(repositories, mock(ProductReferenceQuery.class), descriptors);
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
            for (var ref : List.of(root, issue, pull))
                assertThat(cases.confirms(ref, READER, Set.of(REPOSITORY), Set.of()))
                        .isEqualTo(withoutEvidence.contains(ref.itemId()));
        }
    }

    @Test
    void shouldWithholdLinkedAndUnverifiedReviewsOfTheSameChangeWhenIssuesAreOff() {
        var root = new ItemRef(
                WORKSPACE, REPOSITORY_ITEM, new ItemKind("scm.repository"), REPOSITORY, null, null, 7L, "gitlab");
        var pull = new ItemRef(WORKSPACE, PULL_REQUEST, change.kind(), 12L, REPOSITORY_ITEM, null, 7L, "gitlab");
        when(items.findAll(WORKSPACE, Set.of(PULL_REQUEST))).thenReturn(Map.of(PULL_REQUEST, pull));
        when(items.findAll(WORKSPACE, Set.of(REPOSITORY_ITEM))).thenReturn(Map.of(REPOSITORY_ITEM, root));
        var empty = UUID.randomUUID();
        var linked = UUID.randomUUID();
        var unknown = UUID.randomUUID();
        var missing = UUID.randomUUID();
        var mixed = UUID.randomUUID();
        var unrequested = UUID.randomUUID();
        var ids = Set.of(empty, linked, unknown, missing, mixed, unrequested);
        var none = inventory(SourceContentState.EMPTY);
        var some = inventory(SourceContentState.NON_EMPTY);
        var captures = List.of(
                job(empty, none),
                job(linked, some),
                job(unknown, null),
                job(mixed, none),
                job(mixed, some),
                job(unrequested, inventory(null)));
        when(jobs.findReviewSources(WORKSPACE, ids)).thenReturn(captures);
        var source = new Source(7, REPOSITORY);
        when(repositories.features(WORKSPACE, READER))
                .thenReturn(Map.of(source, Set.of(Feature.CHANGES, Feature.FILES)));
        var reviews = mock(ReviewRepository.class);
        var filters = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null);
        var filter = new ReviewSignals.Filter(filters, ReviewSignals.Signal.ATTEMPT, null);
        var attempts = ids.stream()
                .map(id -> new ReviewSignals.Attempt(
                        id, Instant.EPOCH, "DONE", PULL_REQUEST, 1, null, "JUDGED", null, UUID.randomUUID(), "MET"))
                .toList();
        when(reviews.attempts(WORKSPACE, filters, filter.signal(), null, PageRequest.of(0, 512)))
                .thenReturn(attempts);
        var signals = new ReviewSignals(reviews, access, mock(ReviewAnswers.class), mock(Practices.class));
        var page = PageRequest.of(0, 10);
        var listed = signals.find(WORKSPACE, READER, filter, false, page);
        assertThat(listed.reviews())
                .extracting(ReviewSignals.Match::reviewId)
                .containsExactlyInAnyOrder(empty, unrequested);
        var daily = signals.find(WORKSPACE, READER, filter, true, page);
        assertThat(daily.days()).extracting(ReviewSignals.Day::reviews).containsExactly(2L);
        when(repositories.features(WORKSPACE, READER)).thenReturn(Map.of(source, Feature.ALL));
        var all = signals.find(WORKSPACE, READER, filter, false, page);
        assertThat(all.reviews()).hasSize(ids.size());
    }

    @Test
    void shouldReturnTheSamePageWhenOnlyAnUnreadableReviewMatches() {
        var reviews = mock(ReviewRepository.class);
        var signals = new ReviewSignals(
                reviews, mock(WorkReadAccess.class), mock(ReviewAnswers.class), mock(Practices.class));
        var filters = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null);
        var hidden = new ReviewSignals.Attempt(
                UUID.randomUUID(),
                Instant.EPOCH,
                "DONE",
                PULL_REQUEST,
                1,
                null,
                "JUDGED",
                null,
                UUID.randomUUID(),
                "MET");
        var page = PageRequest.of(0, 10);
        for (var signal : List.of(ReviewSignals.Signal.MET, ReviewSignals.Signal.INCORRECT)) {
            var filter = new ReviewSignals.Filter(filters, signal, null);
            for (boolean daily : List.of(false, true)) {
                when(reviews.attempts(WORKSPACE, filters, signal, null, PageRequest.of(0, 512)))
                        .thenReturn(List.of(hidden))
                        .thenReturn(List.of());
                var matched = signals.find(WORKSPACE, READER, filter, daily, page);
                var unmatched = signals.find(WORKSPACE, READER, filter, daily, page);
                assertThat(matched).as("%s daily=%s", signal, daily).isEqualTo(unmatched);
            }
        }
    }

    private ReviewJobRepository.ReviewSources job(UUID id, @Nullable String summary) {
        var row = mock(ReviewJobRepository.ReviewSources.class);
        when(row.getReviewId()).thenReturn(id);
        when(row.getItemId()).thenReturn(PULL_REQUEST);
        when(row.getSummary()).thenReturn(summary);
        return row;
    }

    private String inventory(@Nullable SourceContentState linked) {
        var evidence = change.evidence();
        var facts = new SourceCaptureFacts(Instant.EPOCH, null, null, null);
        var core = new JobFolderIndex.RetainedSource(
                evidence.recordSource(),
                new SourceCaptureState.Available(
                        SourceContentState.NON_EMPTY, SourceCompleteness.COMPLETE, facts, List.of()));
        var sources = linked == null
                ? List.of(core)
                : List.of(
                        core,
                        new JobFolderIndex.RetainedSource(
                                evidence.linkedIssueSources().iterator().next(),
                                new SourceCaptureState.Available(
                                        linked, SourceCompleteness.COMPLETE, facts, List.of())));
        return mapper.writeValueAsString(new JobFolderIndex.Retained(
                new SourceContractVersion("1.0.0"),
                "a".repeat(64),
                change.kind().value(),
                Instant.EPOCH,
                sources));
    }

    private void item(long id, String kind, long source, @Nullable Long parent) {
        when(items.findAlsoRemoved(WORKSPACE, id))
                .thenReturn(Optional.of(
                        new ItemRef(WORKSPACE, id, new ItemKind(kind), source, parent, null, 7L, "gitlab")));
    }
}
