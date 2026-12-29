package de.tum.cit.aet.hephaestus.work.scm.github.common.listing;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlConfig;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** A Work reader chooses the field and the type. The grant of that page also fences its write. */
@Component
@RequiredArgsConstructor
public class GitHubReads {
    private final RepositorySources sources;
    private final GitHubContent content;
    private final GitHubGraphQlConfig model;

    public Optional<Grant> find(long workspaceId) {
        return sources.source(workspaceId, RepositorySources.Use.REQUEST)
                .map(RepositorySources.Source::grant)
                .filter(grant ->
                        IntegrationKind.GITHUB.path().equals(grant.connection().tool()));
    }

    public Grant begin(long workspaceId) {
        return find(workspaceId).orElseThrow(() -> new ConnectionEndedException(workspaceId));
    }

    /** If the lifecycle changed, the next request refuses the original grant before it sends. */
    public Grant next(Grant previous) {
        return sources.renewed(previous).orElse(previous);
    }

    public static SourceGrant writeGrant(Grant grant) {
        return new SourceGrant(grant.connection().workspaceId(), ConnectionFencingToken.from(grant));
    }

    public record Read<T>(
            @Nullable T value,
            @Nullable ClassificationResult failure,
            @Nullable String gap) {}

    public <T> Read<T> read(
            Grant grant,
            String document,
            Arguments args,
            Waiter waiter,
            String field,
            Class<T> type,
            String... completeLists) {
        var answer = content.read(grant, document, args, waiter);
        long workspace = grant.connection().workspaceId();
        if (answer instanceof GitHubContent.Failed failed)
            return new Read<>(null, GitHubRepositoryPages.classify(workspace, failed.reason()), null);
        var data = (GitHubContent.Data) answer;
        // Like Spring's toEntity, keep a non-null parent when only a child could not be read.
        for (var gap : data.unanswered()) {
            if (field.equals(gap.path()) || field.startsWith(gap.path() + "."))
                return new Read<>(null, GitHubRepositoryPages.classify(workspace, gap.reason()), gap.path());
        }
        var root = model.mapper().readTree(data.text());
        // A list that replaces stored links needs a complete answer, including its children.
        for (String list : completeLists) {
            for (var gap : data.unanswered()) {
                if (gap.path().equals(list) || gap.path().startsWith(list + "."))
                    return new Read<>(null, GitHubRepositoryPages.classify(workspace, gap.reason()), gap.path());
            }
            var connection = root.at("/" + list.replace('.', '/'));
            if (connection.isObject() && !connection.at("/pageInfo/hasNextPage").isBoolean())
                return new Read<>(null, GitHubRepositoryPages.classify(workspace, GitHubContent.Failure.INVALID), list);
        }
        var node = root.at("/" + field.replace('.', '/'));
        T value = node.isMissingNode() || node.isNull() ? null : model.mapper().treeToValue(node, type);
        return new Read<>(value, null, null);
    }
}
