package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubStoredWorkFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.work.spi.WorkPeople;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class ScmCaptureConsentTest extends BaseUnitTest {
    @Test
    void shouldRequireEveryCommitterAndRefuseErasureWithoutRecordingACopy() {
        var provider = new IdentityProvider(IdentityProviderType.GITLAB, "https://code.example");
        provider.setId(1L);
        var copies = mock(PersonDataCopyRecorder.class);
        var removals = mock(Removals.class);
        var consent = new ScmCaptureConsent(
                mock(PersonIdentityResolver.class), mock(People.class), removals, copies, providers(provider));
        var users = mock(UserRepository.class);
        var range = mock(ScmRangeAuthors.class);
        var reviewed =
                new ReviewRepositoryPreparer.PreparedReview(new RepositoryKey(2L, 3L), "a".repeat(40), "b".repeat(40));
        var contributors = new ScmCaptureContributors(users, consent, mock(WorkPeople.class), range);
        when(range.of(reviewed))
                .thenReturn(new ScmRangeAuthors.People(Set.of(5L), Set.of(5L), false))
                .thenReturn(new ScmRangeAuthors.People(Set.of(5L), Set.of(5L), true));
        when(users.findAllById(List.of(5L))).thenReturn(List.of(person(provider, 11L)));
        when(removals.isRemoved(1L, "11", null)).thenReturn(false, true);
        assertThat(contributors.changeAuthors(reviewed)).isEmpty();
        assertThat(contributors.changeAuthors(reviewed)).contains(Set.of(new PersonIdentity(1L, "11", null)));
        assertThat(contributors.changeAuthors(reviewed)).isEmpty();
        verifyNoInteractions(copies);
    }

    @Test
    void shouldKeepExactContributorOriginsWhenNativeIdsCoincide() {
        var first = new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example");
        first.setId(1L);
        var second = new IdentityProvider(IdentityProviderType.GITLAB, "https://other.gitlab.example");
        second.setId(2L);
        var providers = mock(IdentityProviderLookup.class);
        when(providers.requireByIds(Set.of(1L, 2L)))
                .thenReturn(Map.of(
                        1L, new IdentityProviderLookup.Provider(1L, first.getType(), first.getServerUrl()),
                        2L, new IdentityProviderLookup.Provider(2L, second.getType(), second.getServerUrl())));
        var copies = mock(PersonDataCopyRecorder.class);
        var consent = new ScmCaptureConsent(
                mock(PersonIdentityResolver.class), mock(People.class), mock(Removals.class), copies, providers);

        consent.require(List.of(person(first, 11), person(second, 11), person(first, 11)));

        verify(providers).requireByIds(Set.of(1L, 2L));
        verifyNoMoreInteractions(providers);
        verify(copies).recordWriter(new PersonCopyIdentity("GITLAB", "https://gitlab.example", "11", null));
        verify(copies).recordWriter(new PersonCopyIdentity("GITLAB", "https://other.gitlab.example", "11", null));
    }

    @Test
    void shouldRefuseTheCaptureWhenOneOfTheSubjectsChoseNoAi() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var copies = mock(PersonDataCopyRecorder.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var author = person(provider, 11);
        var reviewer = person(provider, 22);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(identities.accountFor(new PersonIdentity(1L, "22", null))).thenReturn(Optional.of(102L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        when(accounts.find(102))
                .thenReturn(Optional.of(new People.AccountView(
                        102, Account.Status.ACTIVE, "Reviewer", AiChoice.NO_AI, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, copies, providers(provider));
        assertThatThrownBy(() -> consent.require(List.of(author, reviewer)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        verifyNoInteractions(copies);
    }

    /**
     * In a read-only snapshot a permit is kept, so a second capture that names the same contributor decides nothing
     * again. Each capture still records its own copy of the contributor's content.
     */
    @Test
    void shouldRecordEachCapturesCopyWhenAPermitIsKeptInOneSnapshot() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var copies = mock(PersonDataCopyRecorder.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var identity = new PersonIdentity(1L, "11", null);
        when(identities.accountFor(identity)).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, copies, providers(provider));
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        try {
            consent.require(List.of(person(provider, 11)));
            consent.require(List.of(person(provider, 11)));
        } finally {
            TransactionSynchronizationManager.clear();
        }

        verify(identities, times(1)).accountFor(identity);
        verify(copies, times(2)).recordWriter(any());
    }

    @Test
    void shouldFailCaptureWhenContributorProviderIdentityIsUnavailable() {
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        var consent = new ScmCaptureConsent(
                mock(PersonIdentityResolver.class),
                mock(People.class),
                mock(Removals.class),
                mock(PersonDataCopyRecorder.class),
                providers(provider));

        assertThatThrownBy(() -> consent.require(List.of(person(provider, 11))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldWithholdAnUnavailableAccountBeforeCopyingItsContributorIdentity() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var copies = mock(PersonDataCopyRecorder.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.DELETING, "Author", AiChoice.CLOUD, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, copies, providers(provider));
        assertThatThrownBy(() -> consent.require(List.of(person(provider, 11))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        when(accounts.find(101)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> consent.require(List.of(person(provider, 11))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        when(identities.accountFor(new PersonIdentity(1, "11", null)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> consent.require(List.of(person(provider, 11))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        verifyNoInteractions(copies);
    }

    @Test
    void shouldWithholdAnAccountWhoseOtherExactIdentityIsSuppressed() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var copies = mock(PersonDataCopyRecorder.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        when(removals.removedAccounts(Set.of(101L))).thenReturn(Set.of(101L));
        var consent = new ScmCaptureConsent(identities, accounts, removals, copies, providers(provider));
        assertThatThrownBy(() -> consent.require(List.of(person(provider, 11))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        verifyNoInteractions(copies);
    }

    @Test
    void shouldDecideAndRecordARetainedFormerContributorByTheNativeIdentityTheOccasionKept() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var copies = mock(PersonDataCopyRecorder.class);
        // No mirror row: the person left the work, and only the occasion still names them.
        var former = new ScmCaptureConsent.Contributor(
                new PersonIdentity(1L, "33", null),
                new PersonCopyIdentity("GITLAB", "https://gitlab.example", "33", null));
        when(identities.accountFor(former.identity())).thenReturn(Optional.of(103L));
        when(accounts.find(103))
                .thenReturn(Optional.of(new People.AccountView(
                        103, Account.Status.ACTIVE, "Former", AiChoice.CLOUD, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, copies, mock(IdentityProviderLookup.class));

        consent.requireContributors(List.of(former, former));
        verify(copies, times(1)).recordWriter(former.copy());

        when(accounts.find(103))
                .thenReturn(Optional.of(new People.AccountView(
                        103, Account.Status.ACTIVE, "Former", AiChoice.NO_AI, Instant.now(), true)));
        assertThatThrownBy(() -> consent.requireContributors(List.of(former)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        when(removals.isRemoved(1L, "33", null)).thenReturn(true);
        assertThatThrownBy(() -> consent.requireContributors(List.of(former)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        verify(copies, times(1)).recordWriter(any());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepCoreMetadataButNotCommitWordsWhenACommitContributorWithholdsConsent(IdentityProviderType kind) {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var provider = new IdentityProvider(kind, "https://scm.example");
        provider.setId(1L);
        var author = person(provider, 11);
        author.setId(11L);
        var contributor = person(provider, 22);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(identities.accountFor(new PersonIdentity(1L, "22", null))).thenReturn(Optional.of(102L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        when(accounts.find(102))
                .thenReturn(Optional.of(new People.AccountView(
                        102, Account.Status.ACTIVE, "Contributor", AiChoice.NO_AI, Instant.now(), true)));
        var users = mock(UserRepository.class);
        when(users.findAllById(List.<Long>of())).thenReturn(List.of());
        when(users.findAllById(List.of(22L))).thenReturn(List.of(contributor));
        var queries = mock(WorkPeople.class);
        when(queries.usersOf(456, Part.COMMIT_AUTHOR, Part.COMMITTER)).thenReturn(Set.of(22L));
        var consent = new ScmCaptureContributors(
                users,
                new ScmCaptureConsent(
                        identities, accounts, removals, mock(PersonDataCopyRecorder.class), providers(provider)),
                queries,
                mock(ScmRangeAuthors.class));
        var repository = new Repository();
        repository.setId(123L);
        repository.setNameWithOwner("owner/repo");
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);
        work.setRepository(repository);
        work.setTitle("Explain the change");
        work.setBody("This change repairs the example.");
        work.setNumber(42);
        work.setState(GitHubWork.State.OPEN);
        work.setBaseRefName("main");
        work.setHeadRefName("feature");
        work.setHeadRefOid("b".repeat(40));
        work.setBaseRefOid("a".repeat(40));
        work.setHtmlUrl("https://scm.example/owner/repo/pull/42");
        var mapper = new ObjectMapper();
        var holder = new ItemRef(
                99, 123, kind == IdentityProviderType.GITLAB ? ScmItemEvents.PROJECT : ScmItemEvents.REPOSITORY, 1L);
        var item = new ItemRef(
                99,
                456,
                kind == IdentityProviderType.GITLAB ? ScmItemEvents.MERGE_REQUEST : ScmItemEvents.PULL_REQUEST,
                1L);
        var items = ScmLabelFixtures.items(holder, item);
        var access = mock(ScmRepositoryAccess.class);
        when(access.authorize(
                        99, 1L, GitHubStoredWorkFixtures.stored(work).work().repository()))
                .thenReturn(new WorkspaceConnectionRef(IntegrationKind.fromName(kind.name()), 99, null, 1L));
        var pullRequests = mock(PullRequestRepository.class);
        GitHubStoredWorkFixtures.holds(pullRequests, 456L, work);
        var stored = GitHubStoredWorkFixtures.over(pullRequests);
        var lookup = new ScmWorkLookup(stored, items, List.of(), new SimpleMeterRegistry());
        var git = mock(GitRepositoryManager.class);
        var preparer = mock(ReviewRepositoryPreparer.class);
        var content = new PullRequestContentSource(
                mapper, git, stored, preparer, mock(DeliveredPullRequestCommentLookup.class));
        // The real capture owner applies consent; the sources this request does not select contribute nothing. A pull
        // request capture never asks the issue source.
        var general = mock(GeneralReviewCommentContentSource.class);
        var threads = mock(ReviewThreadContentSource.class);
        var linked = mock(LinkedWorkItemContentSource.class);
        var tree = mock(RepositoryTreeContentSource.class);
        when(general.capture(any(), any())).thenReturn(CaptureContribution.empty());
        when(threads.capture(any(), any())).thenReturn(CaptureContribution.empty());
        when(linked.capture(any(), any())).thenReturn(CaptureContribution.empty());
        var capture = new ScmWorkCapture(
                content,
                mock(IssueContentSource.class),
                general,
                threads,
                linked,
                tree,
                consent,
                preparer,
                lookup,
                items,
                mock(ScmRetainedOccasionEvidence.class),
                List.of(),
                Clock.systemUTC());
        var service = new ScmItemService(
                items,
                access,
                lookup,
                mock(IssueEvidenceVersion.class),
                mapper,
                capture,
                mock(ScmRetainedOccasionEvidence.class),
                new ScmItemTransactions(),
                Clock.systemUTC());
        var pinned = service.pin(item, null);
        var core = PullRequestContentSource.CORE;
        var diff = PullRequestContentSource.DIFF;
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 0, Set.of(core), "3.5.0", 3, Set.of(core, diff), null);
        var captured = service.capture(pinned, request);
        assertThat(captured.files())
                .containsKey("context/metadata.json")
                .doesNotContainKey(PullRequestContentSource.COMMITS_FILE);
        verify(preparer, never()).prepare(any());
        verifyNoInteractions(git);
        var diffRequest = new CaptureRequest(request.reviewId(), request.jobId(), 0, Set.of(diff), "3.5.0", 3);
        assertThatThrownBy(() -> service.capture(pinned, diffRequest))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        error -> assertThat(error.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
    }

    /** A tree capture asks about the pull request's own people and commits, and about no past committer. */
    @Test
    void shouldAskOnlyThePullRequestsPeopleWhenATreeCaptureChecksConsent() {
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var author = person(provider, 11);
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var users = mock(UserRepository.class);
        var queries = mock(WorkPeople.class);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        var contributors = new ScmCaptureContributors(
                users,
                new ScmCaptureConsent(
                        identities, accounts, removals, mock(PersonDataCopyRecorder.class), providers(provider)),
                queries,
                mock(ScmRangeAuthors.class));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);

        contributors.require(
                current(work, null), Set.of(RepositoryTreeContentSource.KIND), ScmRangeAuthors.People.NONE, List.of());

        verify(queries).usersOf(456, Part.COMMIT_AUTHOR, Part.COMMITTER);
        verify(queries).usersOf(456, Part.COMMIT_AUTHOR);
        verifyNoMoreInteractions(queries);
        verify(identities).accountFor(new PersonIdentity(1L, "11", null));
        verifyNoMoreInteractions(identities);
    }

    /** The reviewed head holds a commit co-author's changes, so their refusal also withholds a tree-only capture. */
    @Test
    void shouldWithholdATreeCaptureWhenACommitCoAuthorOfThePullRequestChoseNoAi() {
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var author = person(provider, 11);
        var coAuthor = person(provider, 22);
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(identities.accountFor(new PersonIdentity(1L, "22", null))).thenReturn(Optional.of(102L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        when(accounts.find(102))
                .thenReturn(Optional.of(new People.AccountView(
                        102, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, Instant.now(), true)));
        var users = mock(UserRepository.class);
        when(users.findAllById(List.of(22L))).thenReturn(List.of(coAuthor));
        var queries = mock(WorkPeople.class);
        when(queries.usersOf(456, Part.COMMIT_AUTHOR, Part.COMMITTER)).thenReturn(Set.of(22L));
        var contributors = new ScmCaptureContributors(
                users,
                new ScmCaptureConsent(
                        identities,
                        accounts,
                        mock(Removals.class),
                        mock(PersonDataCopyRecorder.class),
                        providers(provider)),
                queries,
                mock(ScmRangeAuthors.class));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);

        assertThatThrownBy(() -> contributors.require(
                        current(work, null),
                        Set.of(RepositoryTreeContentSource.KIND),
                        ScmRangeAuthors.People.NONE,
                        List.of()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
    }

    /** The clone names a commit's author before a sync links the stored commit, and their choice already counts. */
    @ParameterizedTest
    @MethodSource("commitSources")
    void shouldWithholdACaptureWhenAPersonThatOnlyTheCloneNamesChoseNoAi(SourceKind source) {
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var author = person(provider, 11);
        var committed = person(provider, 22);
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(identities.accountFor(new PersonIdentity(1L, "22", null))).thenReturn(Optional.of(102L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        when(accounts.find(102))
                .thenReturn(Optional.of(new People.AccountView(
                        102, Account.Status.ACTIVE, "Committed", AiChoice.NO_AI, Instant.now(), true)));
        var users = mock(UserRepository.class);
        when(users.findAllById(List.of(22L))).thenReturn(List.of(committed));
        var contributors = new ScmCaptureContributors(
                users,
                new ScmCaptureConsent(
                        identities,
                        accounts,
                        mock(Removals.class),
                        mock(PersonDataCopyRecorder.class),
                        providers(provider)),
                mock(WorkPeople.class),
                mock(ScmRangeAuthors.class));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);

        assertThatThrownBy(() -> contributors.require(current(work, null), Set.of(source), inRange(22L), List.of()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
    }

    /** A result copies its people from the capture, and an erasure finds the result by them. */
    @ParameterizedTest
    @MethodSource("commitSources")
    void shouldRecordAPersonThatOnlyTheCloneNamesAsAPersonOfTheCapture(SourceKind source) {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.CLOUD);
        var committed = people.add(22, Account.Status.ACTIVE, AiChoice.CLOUD);
        when(people.users.findAllById(List.of(22L))).thenReturn(List.of(committed));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);

        people.contributors().require(current(work, null), Set.of(source), inRange(22L), List.of());

        verify(people.copies).recordWriter(people.copyOf(committed));
    }

    /** A committer alone changed nothing, and an erasure must not take the author's results for them. */
    @Test
    void shouldRecordACommitterAsOnlyNamedUnlessTheyAlsoWroteSomethingThere() {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.CLOUD);
        var stored = people.add(22, Account.Status.ACTIVE, AiChoice.CLOUD);
        var inRange = people.add(33, Account.Status.ACTIVE, AiChoice.CLOUD);
        var coAuthor = people.add(44, Account.Status.ACTIVE, AiChoice.CLOUD);
        var commenter = people.add(55, Account.Status.ACTIVE, AiChoice.CLOUD);
        when(people.queries.usersOf(456, Part.COMMIT_AUTHOR, Part.COMMITTER)).thenReturn(Set.of(11L, 22L, 44L, 55L));
        when(people.queries.usersOf(456, Part.COMMIT_AUTHOR)).thenReturn(Set.of(44L));
        when(people.queries.usersOf(456, Part.DIFF_COMMENT)).thenReturn(Set.of(55L));
        when(people.users.findAllById(any()))
                .thenAnswer(call -> Stream.of(author, stored, inRange, coAuthor, commenter)
                        .filter(user -> call.<List<Long>>getArgument(0).contains(user.getId()))
                        .toList());
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);

        people.contributors()
                .require(
                        current(work, null),
                        Set.of(PullRequestContentSource.DIFF, PullRequestContentSource.COMMENTS),
                        new ScmRangeAuthors.People(Set.of(33L, 44L), Set.of(33L, 44L), true),
                        List.of());

        verify(people.copies).recordWriter(people.copyOf(author));
        verify(people.copies, never()).recordWriter(people.copyOf(author).named());
        verify(people.copies).recordWriter(people.copyOf(stored).named());
        verify(people.copies, never()).recordWriter(people.copyOf(stored));
        verify(people.copies).recordWriter(people.copyOf(inRange).named());
        verify(people.copies, never()).recordWriter(people.copyOf(inRange));
        verify(people.copies).recordWriter(people.copyOf(coAuthor));
        verify(people.copies).recordWriter(people.copyOf(commenter));
    }

    /** The author of the pull request, a reviewer and a commenter are people of the capture, and made no commit. */
    @ParameterizedTest
    @MethodSource("commitSources")
    void shouldRecordOnlyThePeopleOfTheCommitsAsTheOnesWhoMadeTheChange(SourceKind source) {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.CLOUD);
        var coAuthor = people.add(22, Account.Status.ACTIVE, AiChoice.CLOUD);
        var committer = people.add(33, Account.Status.ACTIVE, AiChoice.CLOUD);
        var onlyInTheClone = people.add(44, Account.Status.ACTIVE, AiChoice.CLOUD);
        var reviewer = people.add(55, Account.Status.ACTIVE, AiChoice.CLOUD);
        var commenter = people.add(66, Account.Status.ACTIVE, AiChoice.CLOUD);
        when(people.queries.usersOf(456, Part.COMMIT_AUTHOR, Part.COMMITTER)).thenReturn(Set.of(22L, 33L));
        when(people.queries.usersOf(456, Part.COMMIT_AUTHOR)).thenReturn(Set.of(22L));
        when(people.queries.usersOf(456, Part.DIFF_COMMENT)).thenReturn(Set.of(66L));
        when(people.users.findAllById(any()))
                .thenAnswer(call -> Stream.of(coAuthor, committer, onlyInTheClone, commenter)
                        .filter(user -> call.<List<Long>>getArgument(0).contains(user.getId()))
                        .toList());
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);
        var review = new PullRequestReview();
        review.setAuthor(reviewer);

        people.contributors()
                .require(
                        current(work, review),
                        Set.of(source, PullRequestContentSource.COMMENTS),
                        inRange(44L),
                        List.of(new ScmCaptureConsent.Contributor(
                                new PersonIdentity(1L, "11", null), people.copyOf(author))));

        var makers = ArgumentCaptor.forClass(PersonCopyIdentity.class);
        verify(people.copies, times(3)).recordChangeMaker(makers.capture());
        assertThat(makers.getAllValues())
                .containsExactlyInAnyOrder(
                        people.copyOf(coAuthor),
                        people.copyOf(onlyInTheClone),
                        people.copyOf(committer).named());
        verify(people.copies, atLeastOnce()).recordWriter(people.copyOf(author));
        verify(people.copies).recordWriter(people.copyOf(reviewer));
        verify(people.copies).recordWriter(people.copyOf(commenter));
    }

    @Test
    void shouldRecordNobodyAsMakerOfTheChangeWhenOnePersonRefusesOrTheCaptureHoldsNoChange() {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.CLOUD);
        var coAuthor = people.add(22, Account.Status.ACTIVE, AiChoice.CLOUD);
        var refusing = people.add(33, Account.Status.ACTIVE, AiChoice.NO_AI);
        when(people.queries.usersOf(456, Part.COMMIT_AUTHOR, Part.COMMITTER)).thenReturn(Set.of(22L));
        when(people.users.findAllById(any()))
                .thenAnswer(call -> Stream.of(coAuthor, refusing)
                        .filter(user -> call.<List<Long>>getArgument(0).contains(user.getId()))
                        .toList());
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);

        assertThat(people.contributors().permitsCommitRecords(current(work, null), inRange(22L, 33L), List.of()))
                .isFalse();
        people.contributors()
                .require(current(work, null), Set.of(PullRequestContentSource.CORE), inRange(22L), List.of());
        verify(people.copies, never()).recordChangeMaker(any());

        assertThat(people.contributors().permitsCommitRecords(current(work, null), inRange(22L), List.of()))
                .isTrue();
        verify(people.copies).recordChangeMaker(people.copyOf(coAuthor));
    }

    private static ScmWorkLookup.Work current(PullRequest work, @Nullable PullRequestReview review) {
        var change = GitHubStoredWorkFixtures.stored(work);
        if (review != null) review.setPullRequest(work);
        return new ScmWorkLookup.Work(
                change.work(), null, change, review == null ? null : GitHubStoredWorkFixtures.stored(review));
    }

    /** People who wrote a commit of the captured range. */
    private static ScmRangeAuthors.People inRange(Long... authors) {
        return new ScmRangeAuthors.People(Set.of(authors), Set.of(), true);
    }

    static Stream<SourceKind> commitSources() {
        return Stream.of(PullRequestContentSource.DIFF, RepositoryTreeContentSource.KIND);
    }

    /** The pull request's own author is a subject of the review, so their refusal still withholds the tree. */
    @Test
    void shouldWithholdATreeCaptureOfAPullRequestThatTheRefusingPersonAuthoredWithoutNamingThem() {
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var author = person(provider, 11);
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.NO_AI, Instant.now(), true)));
        var contributors = new ScmCaptureContributors(
                mock(UserRepository.class),
                new ScmCaptureConsent(
                        identities,
                        accounts,
                        mock(Removals.class),
                        mock(PersonDataCopyRecorder.class),
                        providers(provider)),
                mock(WorkPeople.class),
                mock(ScmRangeAuthors.class));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);

        assertThatThrownBy(() -> contributors.require(
                        current(work, null),
                        Set.of(RepositoryTreeContentSource.KIND),
                        ScmRangeAuthors.People.NONE,
                        List.of()))
                .isInstanceOfSatisfying(ItemCaptureException.class, refusal -> {
                    assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD);
                    assertThat(refusal.getMessage()).doesNotContain("11");
                });
    }

    private IdentityProviderLookup providers(IdentityProvider provider) {
        var lookup = mock(IdentityProviderLookup.class);
        if (provider.getId() != null) {
            when(lookup.requireByIds(Set.of(1L)))
                    .thenReturn(Map.of(
                            1L, new IdentityProviderLookup.Provider(1L, provider.getType(), provider.getServerUrl())));
        }
        return lookup;
    }

    @Test
    void shouldLeaveOutOnlyTheWordsOfACommenterWhoChoseNoAiAndReadABlockedOne() {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.CLOUD);
        var refusing = people.add(22, Account.Status.ACTIVE, AiChoice.NO_AI);
        var blocked = people.add(33, Account.Status.BLOCKED, AiChoice.CLOUD);
        var merger = people.add(44, Account.Status.ACTIVE, AiChoice.NO_AI);
        when(people.users.findAllById(argThat(ids ->
                        ids instanceof Collection<?> all && Set.copyOf(all).equals(Set.of(22L, 33L)))))
                .thenReturn(List.of(refusing, blocked));
        when(people.queries.usersOf(456, Part.DIFF_COMMENT)).thenReturn(Set.of(22L, 33L));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);
        work.setMergedBy(merger);
        work.getAssignees().add(merger);

        var leftOut = people.contributors()
                .require(
                        current(work, null),
                        Set.of(PullRequestContentSource.COMMENTS),
                        ScmRangeAuthors.People.NONE,
                        List.of());

        assertThat(leftOut).containsExactly(22L);
        verify(people.copies, never()).recordWriter(people.copyOf(refusing));
        // A merger who chose No AI is only named: the capture runs, and the receipt lets an erasure find the name, as
        // no writer.
        verify(people.copies).recordIdentity(people.copyOf(merger).named());
        verify(people.copies, never()).recordWriter(people.copyOf(merger));
        verify(people.copies, never()).recordWriter(people.copyOf(merger).named());
        verify(people.copies).recordWriter(people.copyOf(blocked));
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,NO_AI", "BLOCKED,CLOUD", "DELETING,CLOUD", "DELETED,CLOUD"})
    void shouldRefuseTheCaptureOfWorkWhoseAuthorRefusesOrIsBlocked(Account.Status status, AiChoice choice) {
        var people = new CapturePeople();
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(people.add(11, status, choice));

        assertThatThrownBy(() -> people.contributors()
                        .require(
                                current(work, null),
                                Set.of(PullRequestContentSource.CORE),
                                ScmRangeAuthors.People.NONE,
                                List.of()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        verifyNoInteractions(people.copies);
    }

    /** On a submitted review the reviewer is the subject; the pull request's author wrote context for it. */
    @Test
    void shouldLeaveOutThePullRequestAuthorsWordsOnAReviewSomeoneElseSubmitted() {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.NO_AI);
        var reviewer = people.add(22, Account.Status.ACTIVE, AiChoice.CLOUD);
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);
        var review = new PullRequestReview();
        review.setAuthor(reviewer);

        var leftOut = people.contributors()
                .require(
                        current(work, review),
                        Set.of(PullRequestContentSource.CORE),
                        ScmRangeAuthors.People.NONE,
                        List.of());

        assertThat(leftOut).containsExactly(11L);
    }

    @Test
    void shouldRefuseACaptureThatNamesAMergerWhoseCopyNoErasureCouldFind() {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.CLOUD);
        var merger = person(people.provider, 44);
        when(people.identities.accountFor(new PersonIdentity(1L, "44", null)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);
        work.setMergedBy(merger);

        assertThatThrownBy(() -> people.contributors()
                        .require(
                                current(work, null),
                                Set.of(PullRequestContentSource.CORE),
                                ScmRangeAuthors.People.NONE,
                                List.of()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        verify(people.copies, never()).recordIdentity(people.copyOf(merger).named());
    }

    @Test
    void shouldStillRefuseACaptureThatOnlyNamesAnErasedMerger() {
        var people = new CapturePeople();
        var author = people.add(11, Account.Status.ACTIVE, AiChoice.CLOUD);
        var merger = person(people.provider, 44);
        when(people.removals.isRemoved(1L, "11", null)).thenReturn(false);
        when(people.removals.isRemoved(1L, "44", null)).thenReturn(true);
        var work = new PullRequest();
        work.setId(456L);
        work.setAuthor(author);
        work.setMergedBy(merger);

        assertThatThrownBy(() -> people.contributors()
                        .require(
                                current(work, null),
                                Set.of(PullRequestContentSource.CORE),
                                ScmRangeAuthors.People.NONE,
                                List.of()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
    }

    /** Mirror people on one GitHub provider, each with an account of the given state and AI choice. */
    private final class CapturePeople {
        final IdentityProvider provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        final PersonIdentityResolver identities = mock(PersonIdentityResolver.class);
        final People accounts = mock(People.class);
        final Removals removals = mock(Removals.class);
        final PersonDataCopyRecorder copies = mock(PersonDataCopyRecorder.class);
        final UserRepository users = mock(UserRepository.class);
        final WorkPeople queries = mock(WorkPeople.class);

        CapturePeople() {
            provider.setId(1L);
        }

        User add(long id, Account.Status status, AiChoice choice) {
            var user = person(provider, id);
            user.setId(id);
            when(identities.accountFor(new PersonIdentity(1L, Long.toString(id), null)))
                    .thenReturn(Optional.of(100 + id));
            when(accounts.find(100 + id))
                    .thenReturn(Optional.of(
                            new People.AccountView(100 + id, status, "Person", choice, Instant.now(), true)));
            return user;
        }

        ScmCaptureContributors contributors() {
            return new ScmCaptureContributors(
                    users,
                    new ScmCaptureConsent(identities, accounts, removals, copies, providers(provider)),
                    queries,
                    mock(ScmRangeAuthors.class));
        }

        PersonCopyIdentity copyOf(User user) {
            return new PersonCopyIdentity(
                    provider.getType().name(), provider.getServerUrl(), Long.toString(user.getNativeId()), null);
        }
    }

    private User person(IdentityProvider provider, long nativeId) {
        var user = new User();
        if (provider.getId() != null) user.setProviderId(Objects.requireNonNull(provider.getId()));
        user.setNativeId(nativeId);
        user.setLogin("person-" + nativeId);
        user.setType(User.Type.USER);
        return user;
    }
}
