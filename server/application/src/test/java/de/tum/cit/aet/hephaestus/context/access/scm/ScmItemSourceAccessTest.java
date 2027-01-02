package de.tum.cit.aet.hephaestus.context.access.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRowFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubStoredWorkFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ScmItemSourceAccessTest extends BaseUnitTest {
    private static final WorkspaceConnectionRef GRANT = new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 41);
    private static final ItemRef ROOT = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, GRANT.connectionId());
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;

    @Test
    void shouldAuthorizeAnIndexedRepositoryWithoutCapturingIt() {
        var fixture = fixture();
        assertThat(fixture.service().permits(ROOT, PURPOSE)).isTrue();
    }

    @Test
    void shouldRejectRemovedOrForeignCanonicalItems() {
        var fixture = fixture();
        when(fixture.index().find(ROOT.workspaceId(), ROOT.itemId()))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(ROOT, true)));
        assertThat(fixture.service().permits(ROOT, PURPOSE)).isFalse();
        var foreign = new ItemRef(9, ROOT.itemId(), ROOT.kind(), null);
        assertThat(fixture.service().permits(foreign, PURPOSE)).isFalse();
    }

    @Test
    void shouldRefuseARepositoryThatNoConnectionReads() {
        var fixture = fixture();
        var detached = new ItemRef(ROOT.workspaceId(), ROOT.itemId(), ROOT.kind(), null);
        fixture.store(detached);
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().permits(detached, PURPOSE, audience)).isFalse();
    }

    @Test
    void shouldRefuseARepositoryWhenOnlyAnotherConnectionMonitorsIt() {
        var fixture = fixture();
        assertThat(fixture.service().permits(ROOT, PURPOSE)).isTrue();
        when(fixture.access().authorize(eq(1L), eq(41L), same(fixture.repository()), any()))
                .thenReturn(
                        new WorkspaceConnectionRef(GRANT.kind(), GRANT.workspaceId(), GRANT.providerAccountId(), 42));
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().permits(ROOT, PURPOSE, audience)).isFalse();
    }

    @Test
    void shouldRefuseARepositoryWhenTheGrantNamesAnotherTool() {
        var fixture = fixture();
        when(fixture.access().authorize(eq(1L), eq(41L), same(fixture.repository()), any()))
                .thenReturn(new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, null, 41L));
        assertThat(fixture.service().permits(ROOT, PURPOSE)).isFalse();
    }

    @Test
    void shouldRejectARepositoryWhoseCurrentConnectionOrMonitorIdentityChanged() {
        var fixture = fixture();
        doThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Changed origin"))
                .when(fixture.access())
                .authorize(eq(1L), eq(41L), same(fixture.repository()), any());
        assertThat(fixture.service().permits(ROOT, PURPOSE)).isFalse();
    }

    @Test
    void shouldRefuseWorkWhileItsSourceNamesARemovedPerson() {
        var fixture = fixture();
        var ref = pull(5);
        fixture.store(ref);
        var pull = stored(3L, false);
        when(fixture.stored().revision(6L)).thenReturn(Optional.of(pull));
        assertThat(fixture.service().permits(ref, PURPOSE)).isTrue();

        when(fixture.sources().isSuppressed(1, "github.pull_request", 6L)).thenReturn(true);
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().permits(ref, PURPOSE, audience)).isFalse();
    }

    @Test
    void shouldRecheckEveryCurrentSubjectWithoutCreatingAccountsOrCopyReceipts() {
        var fixture = fixture();
        var ref = pull(5);
        fixture.store(ref);
        var pull = stored(3L, false);
        when(fixture.stored().revision(6L)).thenReturn(Optional.of(pull));
        when(fixture.contributors().subjectsForSource(1, "github.pull_request", 6))
                .thenReturn(List.of(new PersonIdentity(7, "author", null), new PersonIdentity(7, "coauthor", null)));
        when(fixture.removals().isRemoved(7, "author", null)).thenReturn(false);
        when(fixture.removals().isRemoved(7, "coauthor", null)).thenReturn(false);
        when(fixture.identities().accountFor(new PersonIdentity(7L, "author", null)))
                .thenReturn(Optional.of(8L));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "coauthor", null)))
                .thenReturn(Optional.of(9L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(
                        new People.AccountView(8, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, null, true)));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(
                        new People.AccountView(9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
        for (var status : List.of(Account.Status.BLOCKED, Account.Status.DELETED)) {
            when(fixture.accounts().find(9L))
                    .thenReturn(
                            Optional.of(new People.AccountView(9, status, "Co-author", AiChoice.CLOUD, null, true)));
            assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
        }
        when(fixture.accounts().find(9L)).thenReturn(Optional.empty());
        assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(new People.AccountView(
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
                .thenReturn(Optional.of(
                        new People.AccountView(9, Account.Status.DELETING, "Co-author", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
        when(fixture.accounts().find(9L)).thenReturn(Optional.empty());
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(
                        new People.AccountView(9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isTrue();
        doThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Unmonitored"))
                .when(fixture.access())
                .authorize(eq(1L), eq(41L), same(fixture.repository()), any());
        assertThat(fixture.service().permits(ref, PURPOSE, human)).isFalse();
    }

    @Test
    void shouldDecideASubmittedReviewByItsReviewerAndNotByThePullRequestAuthor() {
        var fixture = fixture();
        var pullRequestRef = pull(10);
        var reviewRef = new ItemRef(1, 12, ScmItemEvents.PULL_REQUEST_REVIEW, GRANT.connectionId());
        fixture.store(pullRequestRef);
        fixture.store(reviewRef);
        var pullRequest = new PullRequest();
        pullRequest.setId(11L);
        var stored = stored(3L, false);
        when(fixture.stored().revision(11L)).thenReturn(Optional.of(stored));
        var review = new PullRequestReview();
        review.setPullRequest(pullRequest);
        var submitted = GitHubStoredWorkFixtures.stored(review);
        when(fixture.stored().review(13L)).thenReturn(Optional.of(submitted));
        when(fixture.contributors().subjectsForSource(1, "github.pull_request", 11))
                .thenReturn(List.of(new PersonIdentity(7, "author", null)));
        when(fixture.contributors().subjectsForSource(1, ScmItemEvents.PULL_REQUEST_REVIEW.value(), 13))
                .thenReturn(List.of(new PersonIdentity(7, "reviewer", null)));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "author", null)))
                .thenReturn(Optional.of(8L));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "reviewer", null)))
                .thenReturn(Optional.of(9L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(
                        new People.AccountView(8, Account.Status.ACTIVE, "Author", AiChoice.NO_AI, null, true)));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(
                        new People.AccountView(9, Account.Status.ACTIVE, "Reviewer", AiChoice.CLOUD, null, true)));

        assertThat(fixture.service().permits(pullRequestRef, PURPOSE)).isFalse();
        assertThat(fixture.service().permits(reviewRef, PURPOSE)).isTrue();

        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(
                        new People.AccountView(9, Account.Status.ACTIVE, "Reviewer", AiChoice.NO_AI, null, true)));
        assertThat(fixture.service().permits(reviewRef, PURPOSE)).isFalse();
        assertThat(fixture.service().permits(reviewRef, PURPOSE, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .isTrue();
    }

    @Test
    void shouldWithholdOnlyTheChangeWhenSomeoneWhoWroteItChoseNoAi() {
        var fixture = fixture();
        var theirs = pull(5);
        var alsoTheirs = pull(7);
        var ofOthers = pull(9);
        var coAuthor = new PersonIdentity(7, "coauthor", null);
        var other = new PersonIdentity(7, "other", null);
        when(fixture.contributors().changeSubjects(1, "github.pull_request", Set.of(6L, 8L, 10L)))
                .thenReturn(Map.of(6L, List.of(other, coAuthor), 8L, List.of(coAuthor), 10L, List.of(other)));
        when(fixture.contributors().changeSubjects(1, "github.repository", Set.of(3L)))
                .thenReturn(Map.of());
        when(fixture.identities().accountFor(other)).thenReturn(Optional.empty());
        when(fixture.identities().accountFor(coAuthor)).thenReturn(Optional.of(9L));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(
                        new People.AccountView(9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        var items = List.of(ROOT, theirs, alsoTheirs, ofOthers);
        when(fixture.selections().nodes(1L, List.of(2L, 5L, 7L, 9L)))
                .thenReturn(List.of(
                        ScmItemRowFixtures.connected(ROOT, 3L, null),
                        ScmItemRowFixtures.connected(theirs, 6L, 2L),
                        ScmItemRowFixtures.connected(alsoTheirs, 8L, 2L),
                        ScmItemRowFixtures.connected(ofOthers, 10L, 2L)));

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
        var theirs = pull(5);
        when(fixture.selections().nodes(1L, List.of(5L)))
                .thenReturn(List.of(ScmItemRowFixtures.connected(theirs, 6L, 2L)));
        var author = new PersonIdentity(7, "author", null);
        when(fixture.contributors().changeSubjects(1, "github.pull_request", Set.of(6L)))
                .thenReturn(Map.of(6L, List.of(author)));
        when(fixture.identities().accountFor(author)).thenReturn(Optional.of(8L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(
                        new People.AccountView(8, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, null, true)));
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().partlyWithheld(List.of(theirs), audience))
                    .isEmpty();

        when(fixture.removals().removedAccounts(Set.of(8L))).thenReturn(Set.of(8L));
        for (var audience : SourceReadAudience.values())
            assertThat(fixture.service().partlyWithheld(List.of(theirs), audience))
                    .containsExactly(theirs);
    }

    @Test
    void shouldWithholdChangesThatNoLongerMatchTheSelectedCopy() {
        var fixture = fixture();
        var change = pull(5);
        var another = new ItemRef(1L, change.itemId(), change.kind(), 42L);
        var wrongKind = new ItemRef(1L, change.itemId(), ScmItemEvents.ISSUE, 41L);
        var elsewhere = new ItemRef(2L, change.itemId(), change.kind(), 41L);
        var refs = List.of(another, wrongKind, elsewhere, pull(6));
        when(fixture.selections().nodes(1L, List.of(5L, 6L)))
                .thenReturn(List.of(ScmItemRowFixtures.connected(change, 6L, 2L)));

        assertThat(fixture.service().partlyErased(refs)).containsExactlyInAnyOrderElementsOf(refs);
        assertThat(fixture.service().partlyWithheld(refs, SourceReadAudience.PROCESSING))
                .containsExactlyInAnyOrderElementsOf(refs);
        verifyNoInteractions(fixture.contributors());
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
        var ref = pull(5);
        fixture.store(ref);
        var pull = stored(3L, false);
        when(fixture.stored().revision(6L)).thenReturn(Optional.of(pull));
        when(fixture.contributors().subjectsForSource(1, "github.pull_request", 6))
                .thenReturn(List.of(new PersonIdentity(7, "author", null), new PersonIdentity(7, "coauthor", null)));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "author", null)))
                .thenReturn(Optional.of(8L));
        when(fixture.identities().accountFor(new PersonIdentity(7L, "coauthor", null)))
                .thenReturn(Optional.of(9L));
        when(fixture.accounts().find(8L))
                .thenReturn(Optional.of(
                        new People.AccountView(8, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, null, true)));
        when(fixture.accounts().find(9L))
                .thenReturn(Optional.of(
                        new People.AccountView(9, Account.Status.ACTIVE, "Co-author", AiChoice.NO_AI, null, true)));
        return ref;
    }

    @Test
    void shouldRefuseWorkThatIsDeletedOfAnotherTypeOrInAnotherRepository() {
        var fixture = fixture();
        var ref = pull(5);
        fixture.store(ref);
        var deleted = stored(3L, true);
        var issue = new StoredRevision(6L, false, 3L, false, null, null, null, null, null);
        var elsewhere = stored(4L, false);
        var unfiled = stored(null, false);
        when(fixture.stored().revision(6L))
                .thenReturn(Optional.of(deleted))
                .thenReturn(Optional.of(issue))
                .thenReturn(Optional.of(elsewhere))
                .thenReturn(Optional.of(unfiled));
        for (int read = 0; read < 4; read++)
            assertThat(fixture.service().permits(ref, PURPOSE)).isFalse();
    }

    private static StoredRevision stored(@Nullable Long repositoryId, boolean deleted) {
        return new StoredRevision(6L, true, repositoryId, deleted, null, null, null, null, null);
    }

    private static ItemRef pull(long itemId) {
        return new ItemRef(1L, itemId, ScmItemEvents.PULL_REQUEST, GRANT.connectionId());
    }

    private Fixture fixture() {
        var index = mock(ItemIndexService.class);
        var stored = mock(StoredWorkReader.class);
        var selections = mock(ScmItemQueryRepository.class);
        lenient().when(selections.repositoryRow(1L, 41L, 2L)).thenReturn(Optional.of(3L));
        var items = new ScmItemAccess(
                index,
                mock(ScmItemRows.class),
                selections,
                stored,
                ScmLabelFixtures.manifests(),
                ScmLabelFixtures.descriptors());
        var access = mock(ScmRepositoryAccess.class);
        var contributors = mock(ScmPersonSourceIdentityContributor.class);
        var removals = mock(Removals.class);
        var sources = mock(SourceSuppressions.class);
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var repository = new StoredRepository(3L, 7L, 3L, "owner/repo", null, null);
        lenient()
                .when(index.find(ROOT.workspaceId(), ROOT.itemId()))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(ROOT, false)));
        lenient()
                .when(access.authorize(eq(1L), eq(41L), same(repository), any()))
                .thenReturn(GRANT);
        lenient().when(stored.repository(3L)).thenReturn(Optional.of(repository));
        var service = new ScmItemSourceAccess(
                items, selections, stored, access, contributors, removals, sources, identities, accounts);
        return new Fixture(
                service,
                index,
                selections,
                stored,
                access,
                contributors,
                removals,
                sources,
                identities,
                accounts,
                repository);
    }

    private record Fixture(
            ScmItemSourceAccess service,
            ItemIndexService index,
            ScmItemQueryRepository selections,
            StoredWorkReader stored,
            ScmRepositoryAccess access,
            ScmPersonSourceIdentityContributor contributors,
            Removals removals,
            SourceSuppressions sources,
            PersonIdentityResolver identities,
            People accounts,
            StoredRepository repository) {
        void store(ItemRef item) {
            if (!item.kind().isRepository() && item.connectionId() != null) {
                lenient()
                        .when(selections.workRow(
                                item.workspaceId(),
                                item.connectionId(),
                                item.itemId(),
                                item.kind().value()))
                        .thenReturn(Optional.of(item.itemId() + 1));
                lenient()
                        .when(index.parentId(item))
                        .thenReturn(Optional.of(item.kind().isChange() ? ROOT.itemId() : 10L));
            }
            lenient()
                    .when(index.find(item.workspaceId(), item.itemId()))
                    .thenReturn(Optional.of(new ItemIndexService.IndexedItem(item, false)));
        }
    }
}
