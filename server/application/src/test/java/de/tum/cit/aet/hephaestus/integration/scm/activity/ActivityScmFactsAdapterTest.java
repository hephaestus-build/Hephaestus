package de.tum.cit.aet.hephaestus.integration.scm.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityScmFacts.ThreadFacts;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class ActivityScmFactsAdapterTest extends BaseUnitTest {
    private static final String GITLAB = "https://gitlab.example.test";

    @Mock
    private UserRepository users;

    @Mock
    private RepositoryRepository repositories;

    @Mock
    private ScmMemberRepository members;

    @Mock
    private TeamRepository teams;

    @Mock
    private PullRequestReviewThreadRepository threads;

    @Mock
    private RepositoryCollaboratorRepository collaborators;

    @Mock
    private AccountIdentityQuery identities;

    @Mock
    private IdentityProviderLookup providers;

    private ActivityScmFactsAdapter facts;

    @BeforeEach
    void setUp() {
        facts = new ActivityScmFactsAdapter(
                users, repositories, members, teams, threads, collaborators, identities, providers);
    }

    @Test
    void shouldReportResolverAuthorAndRepositoryWhenTheThreadHasThem() {
        var pullRequest = pullRequest(user(10L), repository(20L));
        when(threads.findById(1L)).thenReturn(Optional.of(thread(pullRequest, user(30L))));

        assertThat(facts.reviewThread(1L)).contains(new ThreadFacts(20L, 30L, 10L));
    }

    @Test
    void shouldLeaveOutWhatTheThreadLacksWhenItsPullRequestIsIncomplete() {
        when(threads.findById(1L)).thenReturn(Optional.of(thread(pullRequest(null, null), null)));
        when(threads.findById(2L)).thenReturn(Optional.of(thread(null, user(30L))));

        assertThat(facts.reviewThread(1L)).contains(new ThreadFacts(null, null, null));
        assertThat(facts.reviewThread(2L)).contains(new ThreadFacts(null, 30L, null));
        assertThat(facts.reviewThread(3L)).isEmpty();
    }

    @Test
    void shouldReadOnlyTheRepositoriesThatEveryAccountReadsWhenEachHasALinkToTheirProvider() {
        when(identities.activeLinksForAccounts(Set.of(1L, 2L)))
                .thenReturn(Map.of(
                        1L, List.of(link(7L, "101"), new IdentityView(90L, 9L, "U1", "T1")),
                        2L, List.of(link(7L, "102"), link(8L, "201"))));
        when(providers.findById(7L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(7L, IdentityProviderType.GITLAB, GITLAB)));
        when(collaborators.findReadByAll(
                        List.of(5L, 6L),
                        7L,
                        Set.of(101L, 102L),
                        EnumSet.of(
                                RepositoryCollaborator.Permission.TRIAGE,
                                RepositoryCollaborator.Permission.WRITE,
                                RepositoryCollaborator.Permission.MAINTAIN,
                                RepositoryCollaborator.Permission.ADMIN),
                        2L))
                .thenReturn(List.of(5L));

        assertThat(facts.readByAll(List.of(5L, 6L), List.of(1L, 2L))).containsExactly(5L);
        verify(collaborators, never()).findReadByAll(any(), eq(8L), any(), any(), anyLong());
        verify(collaborators, never()).findReadByAll(any(), eq(9L), any(), any(), anyLong());
    }

    private static IdentityView link(long providerId, String providerUserKey) {
        return new IdentityView(providerId * 10, providerId, providerUserKey, "");
    }

    private static PullRequestReviewThread thread(@Nullable PullRequest pullRequest, @Nullable User resolvedBy) {
        var thread = new PullRequestReviewThread();
        thread.setPullRequest(pullRequest);
        thread.setResolvedBy(resolvedBy);
        return thread;
    }

    private static PullRequest pullRequest(@Nullable User author, @Nullable Repository repository) {
        var pullRequest = new PullRequest();
        pullRequest.setAuthor(author);
        pullRequest.setRepository(repository);
        return pullRequest;
    }

    private static User user(long id) {
        var user = new User();
        user.setId(id);
        return user;
    }

    private static Repository repository(long id) {
        var repository = new Repository();
        repository.setId(id);
        return repository;
    }
}
