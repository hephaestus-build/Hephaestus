package de.tum.cit.aet.hephaestus.work.integrations.github.common.listing;

import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Failure;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Gap;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Reason;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Refused;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

/** A Work reader chooses the field and the type. The grant of that page also fences its write. */
@Component
@Slf4j
@RequiredArgsConstructor
public class GitHubReads {
    private final RepositorySources sources;
    private final GitHubContent content;
    private final GitHubGraphQlConfig model;
    private final GitHubGraphQlSyncCoordinator coordinator;

    public Optional<Grant> find(long workspaceId) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        var selected = target == null ? sources.requestGrant(workspaceId) : sources.requestGrant(workspaceId, target);
        return selected.filter(grant -> {
            if (!IntegrationKind.GITHUB.path().equals(grant.connection().tool())) return false;
            WorkReadTarget.requireTarget(workspaceId, grant.connection().connectionId());
            SyncRunFence.requireSource(workspaceId, ConnectionFencingToken.from(grant));
            return true;
        });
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

    public record Query<T>(String document, Waiter waiter, String field, Class<T> type) {}

    public record Read<T>(
            @Nullable T value, @Nullable ClassificationResult failure, boolean missingItem, List<Gap> unanswered) {}

    public <T> Read<T> read(Grant grant, Query<T> query, Arguments args, String... completeLists) {
        var field = query.field();
        var answer = content.read(grant, query.document(), args, query.waiter());
        long workspace = grant.connection().workspaceId();
        if (answer instanceof GitHubContent.Failed failed)
            return new Read<>(null, classify(workspace, failed.reason()), false, List.of());
        var data = (GitHubContent.Data) answer;
        // Like Spring's toEntity, keep a non-null parent when only a child could not be read.
        for (var gap : data.unanswered()) {
            if (field.equals(gap.path()) || field.startsWith(gap.path() + "."))
                return new Read<>(null, classify(workspace, gap.reason()), false, List.of());
        }
        var root = model.mapper().readTree(data.text());
        // An unreadable entry leaves the parent usable but cannot authorize replacement of its links.
        boolean missingItem = false;
        for (String list : completeLists) {
            for (var gap : data.unanswered()) {
                if (gap.path().startsWith(list + ".nodes[")) missingItem = true;
                else if (gap.path().equals(list) || gap.path().startsWith(list + "."))
                    return new Read<>(null, classify(workspace, gap.reason()), false, List.of());
            }
            var connection = root.at("/" + list.replace('.', '/'));
            if (connection.isObject() && !connection.at("/pageInfo/hasNextPage").isBoolean())
                return new Read<>(null, classify(workspace, GitHubContent.Failure.INVALID), false, List.of());
        }
        var node = root.at("/" + field.replace('.', '/'));
        T value = node.isMissingNode() || node.isNull() ? null : model.mapper().treeToValue(node, query.type());
        return new Read<>(value, null, missingItem, data.unanswered());
    }

    public enum Coverage {
        REQUIRE_COMPLETE,
        KEEP_PARTIAL
    }

    public record Listing<T>(
            SourceGrant grant,
            List<T> nodes,
            boolean complete,
            boolean missingItem,
            Instant observedAt,
            @Nullable ClassificationResult missingField,
            @Nullable ClassificationResult failedRequest,
            @Nullable Refused refusal) {
        public boolean rateLimited() {
            return failedRequest != null && failedRequest.category() == Category.RATE_LIMITED;
        }
    }

    /** A repository list can remove rows. Require its owner and an explicit end before any write. */
    public <T> Optional<Listing<T>> completeRepositoryList(
            long workspaceId, Repository repository, String document, String field, Page size, Class<T> type) {
        var path =
                GitHubRepositoryNameParser.parse(repository.getNameWithOwner()).orElse(null);
        if (path == null || repository.getNativeId() == null) return Optional.empty();
        var args = new Arguments(Map.of("owner", path.owner(), "name", path.name()), Map.of(), size);
        var result = collect(
                begin(workspaceId),
                new Query<>(document, Waiter.SYNC, "repository." + field, type),
                args,
                Coverage.REQUIRE_COMPLETE,
                repository.getNativeId());
        if (result.missingItem()) invalid("repository." + field, workspaceId);
        // The repository pass moves on to another list, so keep its final pause before that request.
        var failure = result.failedRequest();
        if (failure != null && failure.category() == Category.RATE_LIMITED)
            coordinator.handleFinalGraphQlFailure(failure, "repository." + field, "workspaceId", workspaceId, log);
        return result.complete() ? Optional.of(result) : Optional.empty();
    }

    /** Fetch the list outside the write transaction. The caller chooses whether it can store a prefix. */
    public <T> Listing<T> collect(
            Grant grant, Query<T> query, Arguments args, Coverage coverage, @Nullable Long repositoryNativeId) {
        return collect(grant, query, args, coverage, repositoryNativeId, (node, head) -> node);
    }

    public <T, R> Listing<R> collect(
            Grant grant,
            Query<T> query,
            Arguments args,
            Coverage coverage,
            @Nullable Long repositoryNativeId,
            BiFunction<T, @Nullable String, R> withHead) {
        var field = query.field();
        Refused refusal = null;
        boolean strict = coverage == Coverage.REQUIRE_COMPLETE;
        var variables = new HashMap<>(args.text());
        var cursors = new HashSet<String>();
        if (variables.containsKey("after")) cursors.add(variables.get("after"));
        var nodes = new ArrayList<R>();
        int total = -1;
        int received = 0;
        int attempt = 0;
        boolean complete = false;
        boolean missingItem = false;
        ClassificationResult failedRequest = null;
        ClassificationResult missingField = null;
        long workspace = grant.connection().workspaceId();
        Instant observedAt = Instant.now();
        // Keep each reader's original page limit, including retries at the same cursor.
        int maxRequests = field.equals("repository.labels") ? MAX_PAGINATION_PAGES : MAX_PAGINATION_PAGES - 1;
        for (int requestNumber = 1; requestNumber <= maxRequests; requestNumber++) {
            if (Thread.currentThread().isInterrupted()) break;
            var request = new Arguments(Map.copyOf(variables), args.numbers(), args.first(), args.timeout());
            var answer = content.read(grant, query.document(), request, query.waiter());
            if (answer instanceof GitHubContent.Failed failed) {
                if (!strict && failed.reason() instanceof Refused refused) {
                    refusal = refused;
                    break;
                }
                if (!strict && missingParent(field, failed.path(), failed.reason())) {
                    complete = true;
                    break;
                }
                var reason = classify(workspace, failed.reason());
                if (!(strict && reason.category() == Category.RATE_LIMITED)
                        && coordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                                reason, attempt++, 3, field, "workspaceId", workspace, log))) continue;
                failedRequest = reason;
                break;
            }
            var data = (GitHubContent.Data) answer;
            try {
                var root = model.mapper().readTree(data.text());
                var list = root.at("/" + field.replace('.', '/'));
                var gaps = data.unanswered();
                if (repositoryNativeId != null && !gaps.isEmpty()) break;
                if (!gaps.isEmpty())
                    gaps = gaps.stream()
                            .filter(gap -> field.equals(gap.path())
                                    || field.startsWith(gap.path() + ".")
                                    || gap.path().startsWith(field + "."))
                            .toList();
                // Spring reports a field error to the enclosing read only when the field has no value.
                // Never replay a page merely because one of its children could not be read.
                if (list.isNull() || list.isMissingNode()) {
                    if (!gaps.isEmpty()) {
                        var gap = gaps.getFirst();
                        missingField = classify(workspace, gap.reason());
                        if (!strict && data.unanswered().size() == 1 && missingParent(field, gap.path(), gap.reason()))
                            complete = true;
                    }
                    break;
                }
                var info = list.path("pageInfo");
                var more = info.path("hasNextPage");
                if (strict && !more.isBoolean()) break;
                if (strict && !gaps.isEmpty()) {
                    missingItem = gaps.stream().allMatch(gap -> gap.path().startsWith(field + ".nodes["));
                    break;
                }
                if (repositoryNativeId != null) {
                    var id = root.at("/repository/databaseId");
                    if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() != repositoryNativeId) break;
                }
                var items = list.path("nodes");
                if (!items.isArray()) break;
                if (total < 0) total = list.path("totalCount").asInt(-1);
                // The overflow check counts raw entries, including nulls that a partial list can skip.
                received += items.size();
                var decoded = new ArrayList<R>();
                int skipped = 0;
                var head = root.at("/repository/pullRequest/headRefOid");
                String sha = head.isString()
                                && data.unanswered().stream()
                                        .noneMatch(gap -> gap.path().equals("repository.pullRequest.headRefOid"))
                        ? head.stringValue()
                        : null;
                for (var item : items) {
                    if (item.isNull()) {
                        skipped++;
                        continue;
                    }
                    if (!item.isObject()) break;
                    decoded.add(withHead.apply(model.mapper().treeToValue(item, query.type()), sha));
                }
                if (decoded.size() + skipped != items.size()) {
                    failedRequest = invalid(field, workspace);
                    break;
                }
                if (strict && skipped > 0) {
                    missingItem = true;
                    break;
                }
                nodes.addAll(decoded);
                if (!more.isBoolean() || !more.booleanValue() || (!strict && items.isEmpty())) {
                    complete = true;
                    break;
                }
                var next = info.path("endCursor");
                if (!next.isString() || next.stringValue().isBlank() || !cursors.add(next.stringValue())) break;
                variables.put("after", next.stringValue());
                attempt = 0;
            } catch (JacksonException exception) {
                failedRequest = invalid(field, workspace);
                break;
            }
        }
        if (total >= 0)
            GraphQlConnectionOverflowDetector.checkPaginated(field, received, total, !complete, query.document());
        if (!complete) log.warn("Incomplete GitHub list: field={}, workspaceId={}", field, workspace);
        return new Listing<>(
                writeGrant(grant),
                strict && !complete ? List.of() : nodes,
                complete,
                missingItem,
                observedAt,
                missingField,
                failedRequest,
                refusal);
    }

    /** A deleted issue has no more comments. A missing pull request keeps its discussion partial. */
    private static boolean missingParent(String field, @Nullable String path, Reason reason) {
        return reason == Failure.NOT_FOUND
                && "repository.issue".equals(path)
                && field.equals("repository.issue.comments");
    }

    private ClassificationResult invalid(String field, long workspace) {
        var failure = ClassificationResult.of(Category.UNKNOWN, "Invalid GitHub item");
        coordinator.handleFinalGraphQlFailure(failure, field, "workspaceId", workspace, log);
        return failure;
    }

    /** The existing sync loop still takes exceptions for a stop and classifications for a failed page. */
    private static ClassificationResult classify(long workspaceId, Reason reason) {
        return switch (reason) {
            case GitHubContent.Missing missing -> throw new InstallationNotFoundException(missing.installationId());
            case Refused refused -> throw new InstallationRefusedException(refused.installationId(), null);
            case GitHubContent.Wait wait -> ClassificationResult.rateLimited(wait.until(), "GitHub limit");
            case Failure.ENDED -> throw new ConnectionEndedException(workspaceId);
            case Failure.INVALID -> ClassificationResult.of(Category.UNKNOWN, "Invalid GitHub answer");
            case Failure other -> ClassificationResult.of(Category.valueOf(other.name()), other.name());
        };
    }
}
