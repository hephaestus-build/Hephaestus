package de.tum.cit.aet.hephaestus.work.scm.github.common.listing;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources.Source;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlTestMapper;
import java.util.Optional;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.HttpGraphQlClient;

/** The fixed connection of SourceWritesFixture with a scripted transport. */
public final class GitHubRepositoryPagesFixture {
    private GitHubRepositoryPagesFixture() {}

    public static Connection.Grant grant(long id) {
        return new Connection.Grant(new Connection(id, 1L, IntegrationKind.GITHUB.path(), null), 0L, 0L);
    }

    public static GitHubReads reads(GitHubContent content) {
        return reads(content, mock(GitHubGraphQlSyncCoordinator.class));
    }

    public static GitHubReads reads(GitHubContent content, GitHubGraphQlSyncCoordinator coordinator) {
        var sources = mock(RepositorySources.class);
        lenient()
                .when(sources.source(anyLong(), eq(RepositorySources.Use.REQUEST)))
                .thenAnswer(call -> Optional.of(new Source(grant(call.getArgument(0, Long.class)))));
        return new GitHubReads(
                sources, content, new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()), coordinator);
    }

    public static GitHubReads over(ApplicationContext context, HttpGraphQlClient client) {
        var model = context.getBean(GitHubGraphQlConfig.class);
        var sources = mock(RepositorySources.class);
        when(sources.source(anyLong(), eq(RepositorySources.Use.REQUEST)))
                .thenAnswer(call -> Optional.of(new Source(new Connection.Grant(
                        new Connection(call.getArgument(0, Long.class), 1L, IntegrationKind.GITHUB.path(), null),
                        0L,
                        0L))));
        return new GitHubReads(
                sources,
                GitHubCallsFixture.content(model, client),
                model,
                context.getBean(GitHubGraphQlSyncCoordinator.class));
    }
}
