package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ScmItemSourceAccessTest extends BaseUnitTest {
    private static final ItemRef ROOT = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 3L, null, null);
    private static final ItemRef FILE = new ItemRef(1, 4, ScmItemEvents.FILE, null, ROOT.itemId(), "src/a.ts");
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;

    @Test
    void shouldAuthorizeAnIndexedFileThroughItsCurrentRepositoryWithoutCapturingIt() {
        var fixture = fixture();
        assertThat(fixture.service().permits(FILE, PURPOSE)).isTrue();
    }

    @Test
    void shouldRejectRemovedOrForeignCanonicalItems() {
        var fixture = fixture();
        when(fixture.items().require(FILE))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Removed"));
        assertThat(fixture.service().permits(FILE, PURPOSE)).isFalse();
        var foreign = new ItemRef(9, FILE.itemId(), FILE.kind(), FILE.sourceId(), FILE.parentId(), FILE.path());
        when(fixture.items().require(foreign))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Foreign"));
        assertThat(fixture.service().permits(foreign, PURPOSE)).isFalse();
    }

    @Test
    void shouldRejectARepositoryWhoseCurrentConnectionOrMonitorIdentityChanged() {
        var fixture = fixture();
        doThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Changed origin"))
                .when(fixture.access())
                .authorize(eq(1L), same(fixture.repository()), any());
        assertThat(fixture.service().permits(FILE, PURPOSE)).isFalse();
    }

    @Test
    void shouldRefuseWorkWhileItsSourceNamesARemovedPerson() {
        var fixture = fixture();
        var ref = new ItemRef(1, 5, ScmItemEvents.PULL_REQUEST, 6L, ROOT.itemId(), null);
        when(fixture.items().parent(ref, ScmItemEvents.REPOSITORY)).thenReturn(ROOT);
        var pull = stored(ROOT.sourceId(), false);
        when(fixture.items().work(ScmItemEvents.PULL_REQUEST, 6L)).thenReturn(Optional.of(pull));
        assertThat(fixture.service().permits(ref, PURPOSE)).isTrue();

        when(fixture.sources().isSuppressed(1, "scm.pull_request", 6L)).thenReturn(true);
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().permits(ref, PURPOSE, audience)).isFalse();
    }

    @Test
    void shouldRecheckEveryCurrentSubjectWithoutCreatingAccountsOrCopyReceipts() {
        var fixture = fixture();
        var ref = new ItemRef(1, 5, ScmItemEvents.PULL_REQUEST, 6L, ROOT.itemId(), null);
        when(fixture.items().parent(ref, ScmItemEvents.REPOSITORY)).thenReturn(ROOT);
        var pull = stored(ROOT.sourceId(), false);
        when(fixture.items().work(ScmItemEvents.PULL_REQUEST, 6L)).thenReturn(Optional.of(pull));
        when(fixture.contributors().subjectsForSource(1, "scm.pull_request", 6))
                .thenReturn(List.of(new PersonIdentity(7, "author", null), new PersonIdentity(7, "coauthor", null)));
        when(fixture.removals().isRemoved(7, "author", null)).thenReturn(false);
        when(fixture.removals().isRemoved(7, "coauthor", null)).thenReturn(false);
        when(fixture.identities().accountFor(new PersonIdentity(7L, "author", null)))
                .thenReturn(Optional.of(8L));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "coauthor", null)))
                .thenReturn(Optional.of(9L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        8, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, null, true)));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
        for (var status : List.of(Account.Status.BLOCKED, Account.Status.DELETED)) {
            when(fixture.accounts().find(9L))
                    .thenReturn(Optional.of(
                            new AccountDirectory.AccountView(9, status, "Co-author", AiChoice.CLOUD, null, true)));
            assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
        }
        when(fixture.accounts().find(9L)).thenReturn(Optional.empty());
        assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.ACTIVE, "Co-author", AiChoice.IN_HOUSE_ONLY, null, true)));
        assertThat(fixture.service().permits(ref, PURPOSE)).isTrue();
        when(fixture.removals().isRemoved(7, "coauthor", null)).thenReturn(true);
        assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
        when(fixture.removals().isRemoved(7, "coauthor", null)).thenReturn(false);
        when(fixture.identities().accountFor(new PersonIdentity(7, "coauthor", null)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
    }

    @Test
    void shouldCountAHumanStandingOverANoAiSubjectWhileEveryAiReadStaysRefused() {
        var fixture = fixture();
        var ref = pullRequestWithNoAiCoAuthor(fixture);
        for (var purpose : SourceUsePurpose.values()) {
            assertThat(fixture.service().permits(ref, purpose)).isFalse();
            assertThat(fixture.service().permits(ref, purpose, SourceReadAudience.PROCESSING))
                    .isFalse();
        }
        assertThat(fixture.service().permits(ref, PURPOSE, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .isTrue();
    }

    @Test
    void shouldKeepEveryOtherSourceControlWhenTheHumanStandingIsRead() {
        var fixture = fixture();
        var ref = pullRequestWithNoAiCoAuthor(fixture);
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        when(fixture.removals().isRemoved(7, "author", null)).thenReturn(false);
        when(fixture.removals().removedAccounts(Set.of(8L))).thenReturn(Set.of());
        when(fixture.removals().isRemoved(7, "coauthor", null)).thenReturn(true);
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
        when(fixture.removals().isRemoved(7, "coauthor", null)).thenReturn(false);
        when(fixture.removals().removedAccounts(Set.of(9L))).thenReturn(Set.of(9L));
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
        when(fixture.removals().removedAccounts(Set.of(9L))).thenReturn(Set.of());
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.DELETING, "Co-author", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
        when(fixture.accounts().find(9L)).thenReturn(Optional.empty());
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isTrue();
        doThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Unmonitored"))
                .when(fixture.access())
                .authorize(eq(1L), same(fixture.repository()), any());
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
    }

    @Test
    void shouldDecideASubmittedReviewByItsReviewerAndNotByThePullRequestAuthor() {
        var fixture = fixture();
        var pullRequestRef = new ItemRef(1, 10, ScmItemEvents.PULL_REQUEST, 11L, ROOT.itemId(), null);
        var reviewRef = new ItemRef(1, 12, ScmItemEvents.PULL_REQUEST_REVIEW, 13L, pullRequestRef.itemId(), null);
        when(fixture.items().parent(pullRequestRef, ScmItemEvents.REPOSITORY)).thenReturn(ROOT);
        when(fixture.items().parent(reviewRef, ScmItemEvents.PULL_REQUEST)).thenReturn(pullRequestRef);
        var pullRequest = new PullRequest();
        pullRequest.setId(11L);
        var stored = stored(ROOT.sourceId(), false);
        when(fixture.items().work(ScmItemEvents.PULL_REQUEST, 11L)).thenReturn(Optional.of(stored));
        var review = new PullRequestReview();
        review.setPullRequest(pullRequest);
        when(fixture.reviews().findById(13L)).thenReturn(Optional.of(review));
        when(fixture.contributors().subjectsForSource(1, "scm.pull_request", 11))
                .thenReturn(List.of(new PersonIdentity(7, "author", null)));
        when(fixture.contributors().subjectsForSource(1, ScmItemEvents.PULL_REQUEST_REVIEW.value(), 13))
                .thenReturn(List.of(new PersonIdentity(7, "reviewer", null)));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "author", null)))
                .thenReturn(Optional.of(8L));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "reviewer", null)))
                .thenReturn(Optional.of(9L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        8, Account.Status.ACTIVE, "Author", AiChoice.NO_AI, null, true)));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.ACTIVE, "Reviewer", AiChoice.CLOUD, null, true)));

        assertThat(fixture.service().permits(pullRequestRef, PURPOSE)).isFalse();
        assertThat(fixture.service().permits(reviewRef, PURPOSE)).isTrue();

        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.ACTIVE, "Reviewer", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(reviewRef, PURPOSE)).isFalse();
        assertThat(fixture.service().permits(reviewRef, PURPOSE, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .isTrue();
    }

    @Test
    void shouldWithholdOnlyTheChangeWhenSomeoneWhoWroteItChoseNoAi() {
        var fixture = fixture();
        var theirs = new ItemRef(1, 5, ScmItemEvents.PULL_REQUEST, 6L, ROOT.itemId(), null);
        var alsoTheirs = new ItemRef(1, 7, ScmItemEvents.PULL_REQUEST, 8L, ROOT.itemId(), null);
        var ofOthers = new ItemRef(1, 9, ScmItemEvents.PULL_REQUEST, 10L, ROOT.itemId(), null);
        var coAuthor = new PersonIdentity(7, "coauthor", null);
        var other = new PersonIdentity(7, "other", null);
        when(fixture.contributors().changeSubjects(1, "scm.pull_request", Set.of(6L, 8L, 10L)))
                .thenReturn(Map.of(6L, List.of(other, coAuthor), 8L, List.of(coAuthor), 10L, List.of(other)));
        when(fixture.contributors().changeSubjects(1, "scm.repository", Set.of(3L)))
                .thenReturn(Map.of());
        when(fixture.identities().accountFor(other)).thenReturn(Optional.empty());
        when(fixture.identities().accountFor(coAuthor)).thenReturn(Optional.of(9L));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        var items = List.of(ROOT, theirs, alsoTheirs, ofOthers);

        assertThat(fixture.service().partlyWithheld(items, SourceReadAudience.PROCESSING))
                .containsExactlyInAnyOrder(theirs, alsoTheirs);
        // Many items are one read: a person who contributed to several of them is looked up once.
        verify(fixture.identities()).accountFor(coAuthor);
        verify(fixture.identities()).accountFor(other);
        assertThat(fixture.service().partlyWithheld(items, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .isEmpty();

        when(fixture.identities().accountFor(other)).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        assertThat(fixture.service().partlyWithheld(items, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .containsExactlyInAnyOrder(theirs, ofOthers);
    }

    @Test
    void shouldWithholdTheChangeOfAnAccountThatIsRemovedFromEveryAudience() {
        var fixture = fixture();
        var theirs = new ItemRef(1, 5, ScmItemEvents.PULL_REQUEST, 6L, ROOT.itemId(), null);
        var author = new PersonIdentity(7, "author", null);
        when(fixture.contributors().changeSubjects(1, "scm.pull_request", Set.of(6L)))
                .thenReturn(Map.of(6L, List.of(author)));
        when(fixture.identities().accountFor(author)).thenReturn(Optional.of(8L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        8, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, null, true)));
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().partlyWithheld(List.of(theirs), audience))
                    .isEmpty();

        when(fixture.removals().removedAccounts(Set.of(8L))).thenReturn(Set.of(8L));
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().partlyWithheld(List.of(theirs), audience))
                    .containsExactly(theirs);
    }

    @Test
    void shouldCountTheDiffTheTreeAndACommitRecordAsTheChange() {
        var service = fixture().service();
        var record = Set.of(PullRequestContentSource.CORE, PullRequestContentSource.COMMENTS);

        assertThat(service.readsWithholdablePart(Set.of(PullRequestContentSource.DIFF), List.of()))
                .isTrue();
        assertThat(service.readsWithholdablePart(Set.of(RepositoryTreeContentSource.KIND), List.of()))
                .isTrue();
        assertThat(service.readsWithholdablePart(record, List.of(PullRequestContentSource.COMMITS_FILE)))
                .isTrue();
        assertThat(service.readsWithholdablePart(record, List.of("context/description.md")))
                .isFalse();
    }

    private ItemRef pullRequestWithNoAiCoAuthor(Fixture fixture) {
        var ref = new ItemRef(1, 5, ScmItemEvents.PULL_REQUEST, 6L, ROOT.itemId(), null);
        when(fixture.items().parent(ref, ScmItemEvents.REPOSITORY)).thenReturn(ROOT);
        var pull = stored(ROOT.sourceId(), false);
        when(fixture.items().work(ScmItemEvents.PULL_REQUEST, 6L)).thenReturn(Optional.of(pull));
        when(fixture.contributors().subjectsForSource(1, "scm.pull_request", 6))
                .thenReturn(List.of(new PersonIdentity(7, "author", null), new PersonIdentity(7, "coauthor", null)));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "author", null)))
                .thenReturn(Optional.of(8L));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "coauthor", null)))
                .thenReturn(Optional.of(9L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        8, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, null, true)));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new AccountDirectory.AccountView(
                        9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        return ref;
    }

    @Test
    void shouldRefuseWorkThatIsDeletedOfAnotherTypeOrInAnotherRepository() {
        var fixture = fixture();
        var ref = new ItemRef(1, 5, ScmItemEvents.PULL_REQUEST, 6L, ROOT.itemId(), null);
        when(fixture.items().parent(ref, ScmItemEvents.REPOSITORY)).thenReturn(ROOT);
        var deleted = stored(ROOT.sourceId(), true);
        var elsewhere = stored(4L, false);
        var unfiled = stored(null, false);
        when(fixture.items().work(ScmItemEvents.PULL_REQUEST, 6L))
                .thenReturn(Optional.of(deleted))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(elsewhere))
                .thenReturn(Optional.of(unfiled));
        for (int read = 0; read < 4; read++)
            assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
    }

    /** The stored relation facts of one issue or pull request; Mockito leaves every other fact empty. */
    private static ScmItemQueryRepository.WorkFacts stored(@Nullable Long repositoryId, boolean deleted) {
        var facts = mock(ScmItemQueryRepository.WorkFacts.class);
        lenient().when(facts.getRepositoryId()).thenReturn(repositoryId);
        lenient().when(facts.getDeleted()).thenReturn(deleted);
        return facts;
    }

    private Fixture fixture() {
        var items = mock(ScmItemAccess.class);
        var repositories = mock(RepositoryRepository.class);
        var reviews = mock(PullRequestReviewRepository.class);
        var access = mock(ScmRepositoryAccess.class);
        var contributors = mock(ScmPersonSourceIdentityContributor.class);
        var removals = mock(Removals.class);
        var sources = mock(SourceSuppressions.class);
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(AccountDirectory.class);
        var repository = new Repository();
        repository.setId(3L);
        lenient().when(items.require(any())).thenAnswer(call -> call.getArgument(0));
        lenient().when(items.parent(FILE, ScmItemEvents.REPOSITORY)).thenReturn(ROOT);
        lenient().when(repositories.findById(3L)).thenReturn(Optional.of(repository));
        var service = new ScmItemSourceAccess(
                items,
                mock(ItemIndexService.class),
                repositories,
                reviews,
                access,
                contributors,
                removals,
                sources,
                identities,
                accounts);
        return new Fixture(
                service, items, reviews, access, contributors, removals, sources, identities, accounts, repository);
    }

    private record Fixture(
            ScmItemSourceAccess service,
            ScmItemAccess items,
            PullRequestReviewRepository reviews,
            ScmRepositoryAccess access,
            ScmPersonSourceIdentityContributor contributors,
            Removals removals,
            SourceSuppressions sources,
            PersonIdentityResolver identities,
            AccountDirectory accounts,
            Repository repository) {}
}
