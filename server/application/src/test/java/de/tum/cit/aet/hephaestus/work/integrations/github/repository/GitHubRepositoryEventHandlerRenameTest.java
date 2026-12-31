package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.dto.GitHubRepositoryEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Result;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

// Renames must update monitors and provider inbox filters as well as mirror rows; stale filters discard subsequent
// repository
// events.
class GitHubRepositoryEventHandlerRenameTest extends BaseUnitTest {

    private static final long NATIVE_ID = 1087937297L;
    private static final long PROVIDER_ID = 7L;
    private static final String OLD_FULL_NAME = "HephaestusTest/payload-fixture-repo";
    private static final String NEW_FULL_NAME = "HephaestusTest/payload-fixture-repo-renamed";
    private static final String NEW_NAME = "payload-fixture-repo-renamed";

    @Mock
    private WorkspaceRepositoryMonitorService monitors;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private RepositoryObservationStore observations;

    private GitHubRepositoryEventHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GitHubRepositoryEventHandler(
                monitors,
                repositoryRepository,
                observations,
                identityProviders,
                syncTargetProvider,
                mock(GitHubWaitingEvents.class));
    }

    private void stubProvider() {
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(PROVIDER_ID));
    }

    private static GitHubRepositoryRefDTO repositoryRef(String name, String fullName) {
        return new GitHubRepositoryRefDTO(NATIVE_ID, "R_node", name, fullName, false, null, "main");
    }

    private static GitHubRepositoryEventDTO renamedEvent() {
        var changes = new GitHubRepositoryEventDTO.Changes(
                new GitHubRepositoryEventDTO.Changes.RepositoryChanges(
                        new GitHubRepositoryEventDTO.Changes.NameChange("payload-fixture-repo")),
                null);
        return new GitHubRepositoryEventDTO("renamed", repositoryRef(NEW_NAME, NEW_FULL_NAME), changes, null, null);
    }

    private static GitHubRepositoryEventDTO transferredEvent() {
        var changes = new GitHubRepositoryEventDTO.Changes(
                null,
                new GitHubRepositoryEventDTO.Changes.OwnerChanges(Map.of("user", Map.of("login", "FelixTJDietrich"))));
        return new GitHubRepositoryEventDTO(
                "transferred", repositoryRef("TestRepository", "HephaestusTest/TestRepository"), changes, null, null);
    }

    @Test
    void renameUpdatesDomainRowAndHealsEveryMonitorByNativeId() {
        stubProvider();
        Repository repository = new Repository();
        repository.setNativeId(NATIVE_ID);
        when(observations.observe(any(), any())).thenReturn(new Result(true, repository));
        repository.setName("payload-fixture-repo");
        repository.setNameWithOwner(OLD_FULL_NAME);
        when(repositoryRepository.findByNativeIdAndProviderId(NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(repository));

        TestEventAttempt.handle(handler, renamedEvent(), TestEventAttempt.receivedAt(Instant.EPOCH));

        verify(observations)
                .observe(
                        RepositoryObservationStore.providerEvent(PROVIDER_ID, NATIVE_ID, Instant.EPOCH),
                        RepositoryObservationStore.Observation.metadata(RepositoryObservationStore.path(
                                NEW_FULL_NAME, NEW_NAME, "https://github.com/" + NEW_FULL_NAME)));
        // The monitor re-key + consumer rebuild — without this the live feed stays frozen.
        verify(syncTargetProvider).reconcileSyncTargetsForRepository(PROVIDER_ID, NATIVE_ID, NEW_FULL_NAME);
        // Never by the stale name.
        verify(repositoryRepository, never()).findByNameWithOwner(anyString());
    }

    @Test
    void transferIntoTheOrgIsHealedLikeARename() {
        stubProvider();
        Repository repository = new Repository();
        repository.setNativeId(NATIVE_ID);
        when(observations.observe(any(), any())).thenReturn(new Result(true, repository));
        repository.setNameWithOwner("FelixTJDietrich/TestRepository");
        when(repositoryRepository.findByNativeIdAndProviderId(NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(repository));

        handle(handler, transferredEvent());

        verify(observations).observe(any(), any());
        verify(syncTargetProvider)
                .reconcileSyncTargetsForRepository(PROVIDER_ID, NATIVE_ID, "HephaestusTest/TestRepository");
    }

    @Test
    void monitorIsHealedEvenWhenNoDomainRowIsMirroredYet() {
        stubProvider();
        when(repositoryRepository.findByNativeIdAndProviderId(NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.empty());

        handle(handler, renamedEvent());

        verify(repositoryRepository, never()).save(any());
        // The monitor is what the provider inbox filter is built from, so it must be re-keyed regardless.
        verify(syncTargetProvider).reconcileSyncTargetsForRepository(PROVIDER_ID, NATIVE_ID, NEW_FULL_NAME);
    }

    @Test
    void shouldNotRenameAReplacementAtThePreviousNameWhenThePayloadHasAKnownId() {
        stubProvider();
        Repository replacement = new Repository();
        replacement.setNativeId(NATIVE_ID + 1);
        replacement.setNameWithOwner(OLD_FULL_NAME);
        when(repositoryRepository.findByNativeIdAndProviderId(NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.empty());

        handle(handler, renamedEvent());

        assertThat(replacement.getNameWithOwner()).isEqualTo(OLD_FULL_NAME);
        verify(repositoryRepository, never()).findByNameWithOwnerAndProviderId(anyString(), anyLong());
        verify(repositoryRepository, never()).save(any());
    }

    @Test
    void shouldUseTheScopedPreviousNameOnlyWhenThePayloadHasNoId() {
        stubProvider();
        Repository repository = new Repository();
        repository.setNativeId(NATIVE_ID);
        when(observations.observe(any(), any())).thenReturn(new Result(true, repository));
        repository.setNativeId(NATIVE_ID);
        repository.setNameWithOwner(OLD_FULL_NAME);
        when(repositoryRepository.findByNameWithOwnerAndProviderId(OLD_FULL_NAME, PROVIDER_ID))
                .thenReturn(Optional.of(repository));
        GitHubRepositoryEventDTO event = renamedEvent();
        handle(
                handler,
                new GitHubRepositoryEventDTO(
                        "renamed",
                        new GitHubRepositoryRefDTO(null, "R_node", NEW_NAME, NEW_FULL_NAME, false, null, "main"),
                        event.changes(),
                        null,
                        null));
        verify(observations).observe(any(), any());
        assertThat(repository.getNativeId()).isEqualTo(NATIVE_ID);
        verify(repositoryRepository, never()).findByNativeIdAndProviderId(anyLong(), anyLong());
    }

    @Test
    void renamesNothingWithoutTheProviderTheEventCameFrom() {
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.empty());

        handle(handler, renamedEvent());

        verify(repositoryRepository, never()).save(any());
        verify(syncTargetProvider, never()).reconcileSyncTargetsForRepository(anyLong(), any(), any());
    }

    @Test
    void unrelatedActionsDoNotTouchTheMonitors() {
        var archived =
                new GitHubRepositoryEventDTO("archived", repositoryRef(NEW_NAME, NEW_FULL_NAME), null, null, null);

        handle(handler, archived);

        verifyNoInteractions(syncTargetProvider);
        verifyNoInteractions(monitors);
    }
}
