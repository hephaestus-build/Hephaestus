package de.tum.cit.aet.hephaestus.work.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class SourceWriterReadTest extends BaseUnitTest {
    private static final String URL = "https://wiki.example.com";
    private static final long CONNECTION_ID = 41L;
    private static final ItemRef ROOT = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 3L, null, null);
    private static final ItemRef PULL = new ItemRef(1, 4, ScmItemEvents.PULL_REQUEST, 5L, 2L, null);
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
    private static final PersonIdentity AUTHOR = new PersonIdentity(7, "author", "team");
    private final Removals removals = mock();
    private final PersonIdentityResolver identities = mock();
    private final People accounts = mock();
    private final ScmItemAccess items = mock();
    private final RepositoryRepository repositories = mock();
    private final PullRequestReviewRepository reviews = mock();
    private final ScmPersonSourceIdentityContributor people = mock();
    private final ItemIndexService index = mock();
    private final ActiveConnections connections = mock();
    private final IdentityProviderLookup origins = mock();
    private final ScmRepositoryAccess access =
            new ScmRepositoryAccess(connections, items, repositories, mock(), mock(), origins);
    private final ScmItemSourceAccess scm = new ScmItemSourceAccess(
            items, index, repositories, reviews, access, people, removals, mock(), identities, accounts);
    private final OutlineDocumentRepository documents = mock();
    private final Outline history = mock();
    private final GitProviderRegistry providers = mock();
    private final OutlineDocumentPermission outline = new OutlineDocumentPermission(
            documents, history, providers, identities, accounts, removals, new OutlineOriginPolicy(Set.of(URL)));

    private void store(ItemRef item) {
        when(index.find(item.workspaceId(), item.itemId()))
                .thenReturn(Optional.of(new ItemIndexService.IndexedItem(item, false, CONNECTION_ID)));
    }

    private void pullRequest() {
        store(PULL);
        store(ROOT);
        when(items.parent(PULL, ScmItemEvents.REPOSITORY)).thenReturn(ROOT);
        var repository = new Repository();
        repository.setId(3L);
        repository.setProviderId(7L);
        when(repositories.findById(3L)).thenReturn(Optional.of(repository));
        when(repositories.isMonitored(1L, 3L)).thenReturn(true);
        var origin = "https://github.com";
        when(origins.findById(7L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(7L, IdentityProviderType.GITHUB, origin)));
        when(connections.findActive(1L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(ActiveConnectionFixtures.gitHubToken(CONNECTION_ID, origin)));
        ScmItemQueryRepository.WorkFacts work = mock();
        when(items.work(PULL.kind(), 5L)).thenReturn(Optional.of(work));
        when(work.getRepositoryId()).thenReturn(3L);
    }

    private void document() {
        when(documents.findAccess(1, 2))
                .thenReturn(Optional.of(new OutlineDocumentAccess(1, 2, 3, "author", null, null, null)));
        when(history.recorded(1, 3)).thenReturn(Optional.of(OutlineClientFixture.server(3, 1, true, URL, URL, "team")));
        when(providers.findProviderId("OUTLINE", URL)).thenReturn(Optional.of(7L));
    }

    @Test
    void shouldCheckAnUnclaimedAccountInTheOrderOfEachSource() {
        pullRequest();
        document();
        when(people.subjectsForSource(1, PULL.kind().value(), 5)).thenReturn(List.of(AUTHOR));
        when(identities.accountFor(AUTHOR)).thenReturn(Optional.of(8L));
        when(accounts.find(8))
                .thenReturn(
                        Optional.of(new People.AccountView(8, Account.Status.UNCLAIMED, "Author", null, null, true)));
        when(identities.accountsAtOtherAddresses(AUTHOR)).thenReturn(List.of(9L));

        assertThat(scm.permits(PULL, PURPOSE)).isTrue();
        assertThat(outline.permits(1, 2)).isTrue();

        var order = inOrder(identities, removals, accounts);
        order.verify(removals).isRemoved(7, "author", "team");
        order.verify(identities).accountFor(AUTHOR);
        order.verify(accounts).find(8);
        order.verify(removals).removedAccounts(Set.of(8L));
        order.verify(removals).isRemoved(7, "author", "team");
        order.verify(identities).accountFor(AUTHOR);
        order.verify(removals).removedAccounts(Set.of(8L));
        order.verify(accounts).find(8);
        order.verify(identities).accountsAtOtherAddresses(AUTHOR);
        order.verify(accounts).find(9);
        order.verifyNoMoreInteractions();
    }

    @Test
    void shouldPropagateAnIdentityFailureOtherThanConflict() {
        pullRequest();
        document();
        when(people.subjectsForSource(1, PULL.kind().value(), 5)).thenReturn(List.of(AUTHOR));
        var failure = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        when(identities.accountFor(AUTHOR)).thenThrow(failure);
        assertThatThrownBy(() -> scm.permits(PULL, PURPOSE)).isSameAs(failure);
        assertThatThrownBy(() -> outline.permits(1, 2)).isSameAs(failure);
    }

    @Test
    void shouldStopBeforeResolvingAnUnrelatedDocumentOrABlankAddress() {
        when(documents.findAccess(1, 2))
                .thenReturn(Optional.of(new OutlineDocumentAccess(1, 4, 3, "author", null, null, null)))
                .thenReturn(Optional.of(new OutlineDocumentAccess(1, 2, 3, "author", null, null, null)));
        assertThat(outline.permits(1, 2)).isFalse();
        verifyNoInteractions(history);
        when(history.recorded(1, 3)).thenReturn(Optional.of(OutlineClientFixture.server(3, 1, true, " ", URL, "team")));
        assertThat(outline.permits(1, 2)).isFalse();
        verifyNoInteractions(providers, identities);
    }

    @Test
    void shouldCheckTheCanonicalParentBeforeReadingItsRepository() {
        store(PULL);
        store(ROOT);
        when(items.parent(PULL, ROOT.kind())).thenReturn(ROOT);
        when(items.require(eq(ROOT), any()))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Foreign"));
        assertThat(scm.permits(PULL, PURPOSE)).isFalse();
        var order = inOrder(items);
        order.verify(items).require(eq(PULL), any());
        order.verify(items).parent(PULL, ROOT.kind());
        order.verify(items).require(eq(ROOT), any());
        verifyNoInteractions(repositories, people);
    }

    @Test
    void shouldSkipOtherAddressesWhenOnlyAHumanReadsAStanding() {
        document();
        assertThat(outline.permits(1, 2, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .isTrue();
        verify(identities).accountFor(AUTHOR);
        verify(identities, never()).accountsAtOtherAddresses(AUTHOR);
    }

    @Test
    void shouldRequireTheStoredReviewAndItsPullRequest() {
        pullRequest();
        var review = new ItemRef(1, 6, ScmItemEvents.PULL_REQUEST_REVIEW, 7L, 4L, null);
        store(review);
        when(items.parent(review, PULL.kind())).thenReturn(PULL);
        var other = new PullRequest();
        other.setId(9L);
        var elsewhere = new PullRequestReview();
        elsewhere.setPullRequest(other);
        when(reviews.findById(7L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new PullRequestReview()))
                .thenReturn(Optional.of(elsewhere));
        assertThat(scm.permits(review, PURPOSE)).isFalse();
        assertThat(scm.permits(review, PURPOSE)).isFalse();
        assertThat(scm.permits(review, PURPOSE)).isFalse();
        verifyNoInteractions(people);
    }

    @Test
    void shouldRefuseAnUnknownKindAnInvalidReferenceOrAMissingRepository() {
        assertThat(scm.permits(new ItemRef(1, 2, new ItemKind("other.kind"), 3L, null, null), PURPOSE))
                .isFalse();
        verifyNoInteractions(index, items);
        for (var item : List.of(
                new ItemRef(1, 2, ROOT.kind(), 3L, 4L, null),
                new ItemRef(1, 2, ROOT.kind(), null, 4L, "a.txt"),
                new ItemRef(1, 4, ScmItemEvents.FILE, 5L, 2L, null),
                new ItemRef(1, 4, PULL.kind(), null, 2L, "a.txt"))) {
            store(item);
            assertThat(scm.permits(item, PURPOSE)).isFalse();
        }
        verifyNoInteractions(repositories, people);
        store(ROOT);
        assertThat(scm.permits(ROOT, PURPOSE)).isFalse();
        verify(repositories).findById(3L);
    }
}
