package de.tum.cit.aet.hephaestus.work.scm.github.common.listing;

import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.DocumentName;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Failure;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Reason;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlConfig;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.core.JacksonException;

/** Only a complete list from the same repository and grant can establish absence. */
@Component
@RequiredArgsConstructor
@Slf4j
public class GitHubRepositoryPages {
    private final RepositorySources sources;
    private final GitHubContent content;
    private final GitHubGraphQlConfig model;
    private final GitHubGraphQlSyncCoordinator coordinator;

    public record Listing<T>(SourceGrant grant, List<T> nodes, boolean complete) {}

    public <T> Optional<Listing<T>> list(
            long workspaceId, Repository repository, DocumentName document, String field, Class<T> type) {
        var path =
                GitHubRepositoryNameParser.parse(repository.getNameWithOwner()).orElse(null);
        if (path == null || repository.getNativeId() == null) return Optional.empty();
        var grant = sources.source(workspaceId, RepositorySources.Use.REQUEST)
                .map(RepositorySources.Source::grant)
                .filter(g -> IntegrationKind.GITHUB.path().equals(g.connection().tool()))
                .orElseThrow(() -> new ConnectionEndedException(workspaceId));
        var write = new SourceGrant(workspaceId, ConnectionFencingToken.from(grant));
        var nodes = new ArrayList<T>();
        var cursors = new HashSet<String>();
        int total = -1;
        boolean complete = false;
        String cursor = null;
        int retry = 0;
        int maximum = document == DocumentName.GetRepositoryLabels ? MAX_PAGINATION_PAGES : MAX_PAGINATION_PAGES - 1;
        for (int page = 0; page < maximum; page++) {
            var args = new Arguments(path.owner(), path.name(), cursor);
            var answer = content.read(grant, document, args, GitHubContent.Waiter.SYNC);
            if (answer instanceof GitHubContent.Failed failed) {
                var reason = classify(workspaceId, document, failed.reason());
                // The client has used the one inline replay allowed after a throttle.
                if (reason.category() == Category.RATE_LIMITED) break;
                if (coordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                        reason, retry++, 3, field, "repositoryId", repository.getId(), log))) continue;
                break;
            }
            var data = (GitHubContent.Data) answer;
            if (!data.unanswered().isEmpty()) break;
            var owner = model.mapper().readTree(data.text()).path("repository");
            var id = owner.path("databaseId");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() != repository.getNativeId()) break;
            var list = owner.path(field);
            if (!list.path("nodes").isArray()) break;
            if (total < 0) total = list.path("totalCount").asInt(-1);
            for (var node : list.path("nodes")) {
                if (!node.isObject()) return Optional.empty();
                try {
                    nodes.add(model.mapper().treeToValue(node, type));
                } catch (JacksonException invalid) {
                    log.warn("Invalid GitHub item: field={}, repositoryId={}", field, repository.getId());
                    return Optional.empty();
                }
            }
            // The generated page type treats an absent hasNextPage as false.
            var info = list.path("pageInfo");
            if (!info.path("hasNextPage").isBoolean()) break;
            if (!info.path("hasNextPage").booleanValue()) {
                complete = total < 0 || nodes.size() == total;
                break;
            }
            if (!info.path("endCursor").isString()) break;
            cursor = info.path("endCursor").stringValue();
            if (cursor.isBlank() || !cursors.add(cursor)) break;
            retry = 0;
        }
        if (total >= 0 && field.equals("milestones"))
            GraphQlConnectionOverflowDetector.checkPaginated(field, nodes.size(), total, !complete, path.name());
        if (!complete) log.warn("Incomplete GitHub list: field={}, repositoryId={}", field, repository.getId());
        return Optional.of(new Listing<>(write, nodes, complete));
    }

    /** The existing sync loop still takes exceptions for a stop and classifications for a failed page. */
    private static ClassificationResult classify(long workspaceId, DocumentName document, Reason reason) {
        return switch (reason) {
            case GitHubContent.Missing missing -> throw new InstallationNotFoundException(missing.installationId());
            case GitHubContent.Refused refused ->
                throw new InstallationRefusedException(refused.installationId(), null);
            case GitHubContent.Wait wait -> ClassificationResult.rateLimited(wait.until(), "GitHub limit");
            case GitHubContent.Denied denied -> {
                var category = denied.credential() ? Category.AUTH_ERROR : Category.FORBIDDEN;
                if (document == DocumentName.GetRepositoryLabels)
                    throw WebClientResponseException.create(
                            denied.credential() ? 401 : 403, category.name(), HttpHeaders.EMPTY, new byte[0], null);
                yield ClassificationResult.of(category, category.name());
            }
            case Failure.ENDED -> throw new ConnectionEndedException(workspaceId);
            case Failure.INVALID -> ClassificationResult.of(Category.UNKNOWN, "Invalid GitHub answer");
            case Failure other -> ClassificationResult.of(Category.valueOf(other.name()), other.name());
        };
    }
}
