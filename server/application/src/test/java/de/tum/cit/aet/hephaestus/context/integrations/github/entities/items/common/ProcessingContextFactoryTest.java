package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubTestEntities;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests for {@link ProcessingContextFactory}.
 * <p>
 * These tests verify that the factory correctly applies repository filtering
 * to webhook events, preventing processing of repositories that should be skipped.
 */
@Tag("unit")
class ProcessingContextFactoryTest {

    private static final long GITHUB_PROVIDER_ID = 1L;

    private RepositoryRepository repositoryRepository;
    private IdentityProviderLookup identityProviders;
    private static final Event DELIVERY = new Event("github", "fixture", 42L, Instant.EPOCH, "", null, 5L);
    private RepositoryScopeFilter repositoryScopeFilter;
    private final ConnectedRepositoryRepository connected = mock(ConnectedRepositoryRepository.class);
    private ProcessingContextFactory factory;

    @BeforeEach
    void setUp() {
        repositoryRepository = mock(RepositoryRepository.class);
        identityProviders = mock(IdentityProviderLookup.class);
        when(identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                .thenReturn(Optional.of(
                        Objects.requireNonNull(TestEntities.gitProvider(GITHUB_PROVIDER_ID, IdentityProviderType.GITHUB)
                                .getId())));
        repositoryScopeFilter = mock(RepositoryScopeFilter.class);
        factory =
                new ProcessingContextFactory(repositoryRepository, identityProviders, repositoryScopeFilter, connected);
    }

    @Nested
    class ForWebhookEvent {

        @Test
        void returnsEmpty_whenRepositoryDataMissing() {
            GitHubWebhookEvent event = mock(GitHubWebhookEvent.class);
            when(event.repository()).thenReturn(null);

            Optional<ProcessingContext> result = factory.forWebhookEvent(DELIVERY, event);

            assertThat(result).isEmpty();
            verifyNoInteractions(repositoryScopeFilter);
            verifyNoInteractions(repositoryRepository);
        }

        @Test
        void returnsEmpty_whenRepositoryFiltered() {
            String repoFullName = "ls1intum/artemis-ansible-collection";
            GitHubWebhookEvent event = createEventWithRepo(repoFullName);
            when(repositoryScopeFilter.isRepositoryAllowed(repoFullName, 1L)).thenReturn(false);

            Optional<ProcessingContext> result = factory.forWebhookEvent(DELIVERY, event);

            assertThat(result).isEmpty();
            verify(repositoryScopeFilter).isRepositoryAllowed(repoFullName, 1L);
            verifyNoInteractions(repositoryRepository); // Should NOT query DB for filtered repos
        }

        @Test
        void shouldReturnNoContextWhenTheGitHubProviderIsUnavailable() {
            String repoFullName = "ls1intum/Hephaestus";
            GitHubWebhookEvent event = createEventWithRepo(repoFullName);
            when(repositoryScopeFilter.isRepositoryAllowed(repoFullName, 1L)).thenReturn(true);
            when(identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL))
                    .thenReturn(Optional.empty());

            assertThat(factory.forWebhookEvent(DELIVERY, event)).isEmpty();
            verifyNoInteractions(repositoryRepository);
        }

        @Test
        void returnsEmpty_whenRepositoryNotInDatabase() {
            String repoFullName = "ls1intum/Hephaestus";
            GitHubWebhookEvent event = createEventWithRepo(repoFullName);
            when(repositoryScopeFilter.isRepositoryAllowed(repoFullName, 1L)).thenReturn(true);
            when(repositoryRepository.findByNativeIdAndServerId(1L, GITHUB_PROVIDER_ID))
                    .thenReturn(Optional.empty());

            Optional<ProcessingContext> result = factory.forWebhookEvent(DELIVERY, event);

            assertThat(result).isEmpty();
        }

        @Test
        void returnsContext_whenRepositoryAllowedAndExists() {
            String repoFullName = "ls1intum/Hephaestus";
            GitHubWebhookEvent event = createEventWithRepo(repoFullName);
            Repository repository = GitHubTestEntities.repository(1L, repoFullName);
            repository.setOrganization(null);

            when(repositoryScopeFilter.isRepositoryAllowed(repoFullName, 1L)).thenReturn(true);
            when(repositoryRepository.findByNativeIdAndServerId(1L, GITHUB_PROVIDER_ID))
                    .thenReturn(Optional.of(repository));

            Optional<ProcessingContext> result = factory.forWebhookEvent(DELIVERY, event);

            assertThat(result).isPresent();
            assertThat(result.get().repository()).isEqualTo(repository);
            assertThat(result.get().scopeId()).isEqualTo(42L);
        }

        @Test
        void shouldNeverChooseAWorkspaceByNameForAnInstallationEvent() {
            String name = "shared/project";
            var repository = GitHubTestEntities.repository(1L, name);
            repository.setOrganization(GitHubTestEntities.organization(1L, "shared"));
            when(repositoryScopeFilter.isRepositoryAllowed(name, 1L)).thenReturn(true);
            when(repositoryRepository.findByNativeIdAndServerId(1L, GITHUB_PROVIDER_ID))
                    .thenReturn(Optional.of(repository));
            var installation = new Event("github", "fixture", null, Instant.EPOCH, "", null, null);
            var payload = createEventWithRepo(name);
            assertThat(factory.forWebhookEvent(DELIVERY, payload).orElseThrow().scopeId())
                    .isEqualTo(42L);
            assertThat(factory.forWebhookEvent(installation, payload)
                            .orElseThrow()
                            .scopeId())
                    .isNull();
            assertThat(ProcessingContext.forSync(99L, repository, IdentityProviderType.GITHUB)
                            .scopeId())
                    .isEqualTo(99L);
            assertThat(factory.forWebhookEvent(DELIVERY, payload).orElseThrow().scopeId())
                    .isEqualTo(42L);
        }

        @Test
        void checksFilterBeforeDatabase() {
            String repoFullName = "ls1intum/some-repo";
            GitHubWebhookEvent event = createEventWithRepo(repoFullName);
            when(repositoryScopeFilter.isRepositoryAllowed(repoFullName, 1L)).thenReturn(false);

            factory.forWebhookEvent(DELIVERY, event);

            verify(repositoryScopeFilter).isRepositoryAllowed(repoFullName, 1L);
            verifyNoInteractions(repositoryRepository);
        }

        private GitHubWebhookEvent createEventWithRepo(String fullName) {
            GitHubWebhookEvent event = mock(GitHubWebhookEvent.class);
            GitHubRepositoryRefDTO repoInfo =
                    new GitHubRepositoryRefDTO(1L, "node_id", "repo", fullName, false, "url", null);
            when(event.repository()).thenReturn(repoInfo);
            when(event.action()).thenReturn("opened");
            return event;
        }
    }

    @Nested
    class ForRelatedIssue {

        private final ProcessingContext delivering = ProcessingContext.forWebhook(
                7L,
                GitHubTestEntities.repository(1L, "ls1intum/Hephaestus"),
                "blocked_by_added",
                IdentityProviderType.GITHUB);

        @Test
        void shouldKeepTheDeliveringRepositoryWhenThePayloadNamesNone() {
            Optional<ProcessingContext> result = factory.forRelatedIssue(delivering, null, "blocked_by_added");

            assertThat(result).contains(delivering);
            verifyNoInteractions(repositoryScopeFilter, repositoryRepository);
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(longs = 2L)
        void shouldUseTheNamedRepositoryWhenItIsSynchronized(@Nullable Long nativeId) {
            String repoFullName = "ls1intum/Artemis";
            Repository named = GitHubTestEntities.repository(2L, repoFullName);
            named.setOrganization(null);
            when(repositoryScopeFilter.isRepositoryAllowed(repoFullName, nativeId))
                    .thenReturn(true);
            if (nativeId == null) {
                when(repositoryRepository.findByNameWithOwnerAndServerId(repoFullName, GITHUB_PROVIDER_ID))
                        .thenReturn(Optional.of(named));
            } else {
                when(repositoryRepository.findByNativeIdAndServerId(nativeId, GITHUB_PROVIDER_ID))
                        .thenReturn(Optional.of(named));
            }
            when(connected.findByWorkspaceIdAndSourceRepositoryId(7L, 2L))
                    .thenReturn(List.of(new ConnectedRepository()));

            Optional<ProcessingContext> result =
                    factory.forRelatedIssue(delivering, repositoryRef(repoFullName, nativeId), "blocked_by_added");

            assertThat(result).hasValueSatisfying(context -> {
                assertThat(context.repository()).isEqualTo(named);
                assertThat(context.scopeId()).isEqualTo(7L);
                assertThat(context.webhookAction()).isEqualTo("blocked_by_added");
            });
        }

        private static GitHubRepositoryRefDTO repositoryRef(String fullName, @Nullable Long nativeId) {
            return new GitHubRepositoryRefDTO(nativeId, "node_id", "repo", fullName, false, "url", null);
        }
    }
}
