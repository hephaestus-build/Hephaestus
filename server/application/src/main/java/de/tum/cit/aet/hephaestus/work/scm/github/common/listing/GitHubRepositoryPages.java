package de.tum.cit.aet.hephaestus.work.scm.github.common.listing;

import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Failure;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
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

    public record Listing<T>(SourceGrant grant, List<T> nodes, boolean complete, Instant observedAt) {}

    public <T> Optional<Listing<T>> list(
            long workspaceId, Repository repository, String document, String field, Page size, Class<T> type) {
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
        var variables = new HashMap<>(Map.of("owner", path.owner(), "name", path.name()));
        Instant observedAt = Instant.now();
        for (int page = 1; page < MAX_PAGINATION_PAGES; page++) {
            if (Thread.currentThread().isInterrupted()) break;
            if (cursor != null) variables.put("after", cursor);
            var args = new Arguments(Map.copyOf(variables), Map.of(), size);
            var answer = content.read(grant, document, args, GitHubContent.Waiter.SYNC);
            if (answer instanceof GitHubContent.Failed failed) {
                var reason = classify(workspaceId, failed.reason());
                if (reason.category() == Category.RATE_LIMITED) {
                    coordinator.handleFinalGraphQlFailure(reason, field, "repositoryId", repository.getId(), log);
                } else if (coordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                        reason, retry++, 3, field, "repositoryId", repository.getId(), log))) continue;
                return Optional.empty();
            }
            var data = (GitHubContent.Data) answer;
            if (!data.unanswered().isEmpty()) break;
            try {
                var owner = model.mapper().readTree(data.text()).path("repository");
                var id = owner.path("databaseId");
                if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() != repository.getNativeId())
                    break;
                var list = owner.path(field);
                if (!list.path("nodes").isArray()) break;
                if (total < 0) total = list.path("totalCount").asInt(-1);
                for (var node : list.path("nodes")) {
                    if (!node.isObject()) return invalid(field, repository);
                    nodes.add(model.mapper().treeToValue(node, type));
                }
                // The generated page type treats an absent hasNextPage as false.
                var info = list.path("pageInfo");
                if (!info.path("hasNextPage").isBoolean()) break;
                if (!info.path("hasNextPage").booleanValue()) {
                    complete = true;
                    break;
                }
                if (!info.path("endCursor").isString()) break;
                cursor = info.path("endCursor").stringValue();
                if (cursor.isBlank() || !cursors.add(cursor)) break;
                retry = 0;
            } catch (JacksonException invalid) {
                return invalid(field, repository);
            }
        }
        if (total >= 0)
            GraphQlConnectionOverflowDetector.checkPaginated(field, nodes.size(), total, !complete, path.name());
        if (!complete) log.warn("Incomplete GitHub list: field={}, repositoryId={}", field, repository.getId());
        return Optional.of(new Listing<>(write, nodes, complete, observedAt));
    }

    private <T> Optional<Listing<T>> invalid(String field, Repository repository) {
        coordinator.handleFinalGraphQlFailure(
                ClassificationResult.of(Category.UNKNOWN, "Invalid GitHub item"),
                field,
                "repositoryId",
                repository.getId(),
                log);
        return Optional.empty();
    }

    /** The existing sync loop still takes exceptions for a stop and classifications for a failed page. */
    public static ClassificationResult classify(long workspaceId, Reason reason) {
        return switch (reason) {
            case GitHubContent.Missing missing -> throw new InstallationNotFoundException(missing.installationId());
            case GitHubContent.Refused refused ->
                throw new InstallationRefusedException(refused.installationId(), null);
            case GitHubContent.Wait wait -> ClassificationResult.rateLimited(wait.until(), "GitHub limit");
            case GitHubContent.Denied denied -> {
                var category = denied.credential() ? Category.AUTH_ERROR : Category.FORBIDDEN;
                yield ClassificationResult.of(category, category.name());
            }
            case Failure.ENDED -> throw new ConnectionEndedException(workspaceId);
            case Failure.INVALID -> ClassificationResult.of(Category.UNKNOWN, "Invalid GitHub answer");
            case Failure other -> ClassificationResult.of(Category.valueOf(other.name()), other.name());
        };
    }
}
