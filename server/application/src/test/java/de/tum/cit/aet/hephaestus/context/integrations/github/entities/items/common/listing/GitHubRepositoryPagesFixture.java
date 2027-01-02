package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestMapper;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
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
                .when(sources.requestGrant(anyLong()))
                .thenAnswer(call -> Optional.of(grant(call.getArgument(0, Long.class))));
        return new GitHubReads(
                sources, content, new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()), coordinator);
    }

    public static GitHubReads over(ApplicationContext context, HttpGraphQlClient client) {
        var model = context.getBean(GitHubGraphQlConfig.class);
        var sources = mock(RepositorySources.class);
        when(sources.requestGrant(anyLong())).thenAnswer(call -> Optional.of(grant(call.getArgument(0, Long.class))));
        return new GitHubReads(
                sources,
                GitHubCallsFixture.content(model, client),
                model,
                context.getBean(GitHubGraphQlSyncCoordinator.class));
    }

    /** The stored connection fences each read and each write, and only the answers of GitHub are of the test. */
    public static GitHubReads overStoredConnections(ApplicationContext context, HttpGraphQlClient client) {
        var model = context.getBean(GitHubGraphQlConfig.class);
        return new GitHubReads(
                context.getBean(RepositorySources.class),
                GitHubCallsFixture.content(model, client),
                model,
                context.getBean(GitHubGraphQlSyncCoordinator.class));
    }

    /** An answer with {@code value}, of a generated type, at {@code field}. */
    public static GitHubContent.Data answer(String field, Object value) {
        return answer(field, value, null);
    }

    /** @param parentId the ID that the answer gives to the resource around {@code field} */
    public static GitHubContent.Data answer(String field, Object value, @Nullable Long parentId) {
        var mapper = GitHubGraphQlTestMapper.create();
        var root = mapper.createObjectNode();
        var parent = root;
        var names = List.of(field.split("\\."));
        for (var name : names.subList(0, names.size() - 1)) parent = parent.putObject(name);
        if (parentId != null) parent.put("databaseId", parentId);
        parent.set(names.getLast(), mapper.valueToTree(value));
        return new GitHubContent.Data(mapper.writeValueAsString(root), List.of());
    }
}
