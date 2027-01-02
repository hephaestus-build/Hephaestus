package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubHeadCheckRunsRereadTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-10-27T12:00:00Z");
    private static final String REPOSITORY = "acme/web";
    private static final long GITHUB = 1L;

    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final RepositoryRepository repositories = mock(RepositoryRepository.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final GitHubCommitCheckRuns checkRuns = mock(GitHubCommitCheckRuns.class);
    private final HeadCheckRunsRecorder recorder = mock(HeadCheckRunsRecorder.class);
    private final GitHubHeadCheckRunsReread reread = new GitHubHeadCheckRunsReread(
            providers, repositories, pullRequests, checkRuns, recorder, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void githubProvider() {
        var github = new IdentityProvider();
        github.setId(GITHUB);
        when(providers.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                .thenReturn(Optional.of(Objects.requireNonNull(github.getId())));
    }

    @Test
    void shouldReadTheUnfinishedHeadsOfTheLastDayAgain() {
        var repository = new Repository();
        repository.setId(7L);
        repository.setNameWithOwner(REPOSITORY);
        when(repositories.findByNameWithOwnerAndServerId(REPOSITORY, GITHUB)).thenReturn(Optional.of(repository));
        String lagging = "a".repeat(40);
        when(pullRequests.findOpenHeadsWithUnfinishedChecks(7L, NOW.minus(Duration.ofHours(24))))
                .thenReturn(List.of(lagging));
        var settled = new HeadCheckRuns(lagging, List.of(), true, NOW, null);
        doAnswer(call -> {
                    call.<Consumer<HeadCheckRuns>>getArgument(3).accept(settled);
                    return null;
                })
                .when(checkRuns)
                .read(eq(3L), eq(REPOSITORY), eq(lagging), any(), eq(true));

        reread.reread(3L, REPOSITORY);

        verify(recorder).observe(eq(7L), eq(settled), any(), any());
    }

    @Test
    void shouldReadNothingForARepositoryOfTheSameNameThatOnlyAnotherProviderHolds() {
        var enterprise = new Repository();
        enterprise.setId(8L);
        enterprise.setNameWithOwner(REPOSITORY);
        lenient().when(repositories.findByNameWithOwner(REPOSITORY)).thenReturn(Optional.of(enterprise));
        when(repositories.findByNameWithOwnerAndServerId(REPOSITORY, GITHUB)).thenReturn(Optional.empty());

        reread.reread(3L, REPOSITORY);

        verifyNoInteractions(pullRequests);
        verify(checkRuns, never()).read(any(Long.class), anyString(), anyString(), any(), eq(true));
    }

    @Test
    void shouldStopTheSyncWhenTheCheckRunReadLosesTheJob() {
        var repository = new Repository();
        repository.setId(7L);
        repository.setNameWithOwner(REPOSITORY);
        when(repositories.findByNameWithOwnerAndServerId(REPOSITORY, GITHUB)).thenReturn(Optional.of(repository));
        String sha = "a".repeat(40);
        when(pullRequests.findOpenHeadsWithUnfinishedChecks(7L, NOW.minus(Duration.ofHours(24))))
                .thenReturn(List.of(sha));
        var lost = mock(SyncRunLostException.class);
        doThrow(lost).when(checkRuns).read(eq(3L), eq(REPOSITORY), eq(sha), any(), eq(true));

        assertThatThrownBy(() -> reread.reread(3L, REPOSITORY)).isSameAs(lost);
    }
}
