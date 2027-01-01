package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitLabCommitSyncServiceTest extends BaseUnitTest {

    private final List<URI> asked = new ArrayList<>();

    /** A repository with no new commits answers its first page empty: the read reached the end. */
    @Test
    void shouldReportCompletedWhenTheFirstCommitPageIsEmpty() {
        SyncResult result = service(ClientResponse.create(HttpStatus.OK))
                .syncCommitsForRepository(1L, repository(), null, mock(GitLabProjectAdmission.ProjectRead.class));

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
    }

    @Test
    void shouldAskForTheBranchAndTheTimeAsTheyAre() {
        var repository = repository();
        repository.setDefaultBranch("release/1.0");

        service(ClientResponse.create(HttpStatus.OK))
                .syncCommitsForRepository(
                        1L,
                        repository,
                        OffsetDateTime.parse("2026-12-22T10:00:05+01:00"),
                        mock(GitLabProjectAdmission.ProjectRead.class));

        assertThat(asked)
                .extracting(URI::getQuery)
                .containsExactly("ref_name=release/1.0&per_page=100&page=1&since=2026-12-22T10:00:05+01:00");
    }

    @Test
    void shouldReportTheRateLimitWhenGitLabMakesTheReadWait() {
        SyncResult result = service(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS))
                .syncCommitsForRepository(1L, repository(), null, mock(GitLabProjectAdmission.ProjectRead.class));

        assertThat(result).isEqualTo(SyncResult.abortedRateLimit(0));
    }

    private GitLabCommitSyncService service(ClientResponse.Builder answer) {
        var admission = mock(GitLabProjectAdmission.class);
        when(admission.current(any())).thenReturn(true);
        return new GitLabCommitSyncService(
                mock(CommitRepository.class),
                mock(CommitContributorRepository.class),
                mock(CommitAuthorResolver.class),
                GitLabCallsFixture.answeredBy(1L, "https://gitlab.example.com", "token", request -> {
                    asked.add(request.url());
                    return Mono.just(answer.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body("[]")
                            .build());
                }),
                event -> {},
                admission);
    }

    private static Project repository() {
        var provider = new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.com");
        provider.setId(2L);
        var repository = new Project();
        repository.setPathWithNamespace("group/project");
        repository.setDefaultBranch("main");
        repository.setNativeId(7L);
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        return repository;
    }
}
