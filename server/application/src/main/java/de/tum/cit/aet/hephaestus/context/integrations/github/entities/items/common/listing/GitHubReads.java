package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Gap;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Reason;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Refused;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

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
            @Nullable T value,
            @Nullable ClassificationResult failure,
            boolean missingItem,
            List<Gap> unanswered,
            JsonNode answer) {
        private static <T> Read<T> failed(ClassificationResult failure) {
            return new Read<>(null, failure, false, List.of(), MissingNode.getInstance());
        }
    }

    /** As {@link #read}, and once more after each error that can pass. */
    public <T> Read<T> readRepeatedly(Grant grant, Query<T> query, Arguments args) {
        for (int attempt = 0; ; attempt++) {
            Read<T> read = read(grant, query, args);
            if (read.failure() == null || !again(query.field(), query.waiter(), read.failure(), attempt, grant))
                return read;
        }
    }

    public <T> Read<T> read(Grant grant, Query<T> query, Arguments args, String... completeLists) {
        var field = query.field();
        var answer = content.read(grant, query.document(), args, query.waiter());
        long workspace = grant.connection().workspaceId();
        if (answer instanceof GitHubContent.Failed failed) return Read.failed(classify(workspace, failed.reason()));
        var data = (GitHubContent.Data) answer;
        // Like Spring's toEntity, keep a non-null parent when only a child could not be read.
        for (var gap : data.unanswered()) {
            if (field.equals(gap.path()) || field.startsWith(gap.path() + "."))
                return Read.failed(classify(workspace, gap.reason()));
        }
        var root = model.mapper().readTree(data.text());
        // An unreadable entry leaves the parent usable but cannot authorize replacement of its links.
        boolean missingItem = false;
        for (String list : completeLists) {
            for (var gap : data.unanswered()) {
                if (gap.path().startsWith(list + ".nodes[")) missingItem = true;
                else if (gap.path().equals(list) || gap.path().startsWith(list + "."))
                    return Read.failed(classify(workspace, gap.reason()));
            }
            var connection = root.at("/" + list.replace('.', '/'));
            if (connection.isObject() && !connection.at("/pageInfo/hasNextPage").isBoolean())
                return Read.failed(classify(workspace, GitHubContent.Failure.INVALID));
        }
        var node = root.at("/" + field.replace('.', '/'));
        T value = node.isMissingNode() || node.isNull() ? null : model.mapper().treeToValue(node, query.type());
        return new Read<>(value, null, missingItem, data.unanswered(), root);
    }

    /** Where every page names the resource that holds the list, and the ID that the stored one has. */
    public record Owner(String idPath, @Nullable Long nativeId) {
        /** Also true where GitHub sent no resource at all: that is no other one. */
        private boolean isIn(JsonNode root) {
            var resource = at(root, idPath.substring(0, idPath.lastIndexOf('.')));
            if (resource.isNull() || resource.isMissingNode()) return true;
            var id = at(root, idPath);
            return nativeId != null && id.isIntegralNumber() && id.canConvertToLong() && id.longValue() == nativeId;
        }
    }

    /**
     * One list of an answer. {@code entries} is the array of the connection that is read: {@code edges} where the edge
     * says more than its node, such as a role.
     *
     * @param owner what each page must name, because a query by name can reach another resource between two pages
     * @param counted whether the entries must reach GitHub's {@code totalCount}. Some connections count more than they
     *     list, such as the members of a team
     * @param stopsAtLimit whether a limit of GitHub ends the read. The client has already waited and asked again
     */
    public record ListQuery<T>(
            String document,
            String field,
            String entries,
            Class<T> type,
            Waiter waiter,
            @Nullable Owner owner,
            boolean counted,
            boolean stopsAtLimit) {
        public static <T> ListQuery<T> nodes(String document, String field, Class<T> type) {
            return new ListQuery<>(document, field, "nodes", type, Waiter.SYNC, null, false, false);
        }

        public static <T> ListQuery<T> edges(String document, String field, Class<T> type) {
            return new ListQuery<>(document, field, "edges", type, Waiter.SYNC, null, false, false);
        }

        public ListQuery<T> of(String idPath, @Nullable Long nativeId) {
            return new ListQuery<>(
                    document, field, entries, type, waiter, new Owner(idPath, nativeId), counted, stopsAtLimit);
        }

        public ListQuery<T> allCounted() {
            return new ListQuery<>(document, field, entries, type, waiter, owner, true, stopsAtLimit);
        }

        public ListQuery<T> endingAtLimit() {
            return new ListQuery<>(document, field, entries, type, waiter, owner, counted, true);
        }

        public ListQuery<T> waitedForBy(Waiter who) {
            return new ListQuery<>(document, field, entries, type, who, owner, counted, stopsAtLimit);
        }

        private String parent() {
            return field.substring(0, field.lastIndexOf('.'));
        }

        /** Whether the refused path is the resource with the list. A query of one resource is refused as a whole too. */
        private boolean asksFor(@Nullable String refused) {
            return parent().equals(refused) || ("".equals(refused) && !parent().contains("."));
        }
    }

    /**
     * @param grant the grant that read this page and fences its write
     * @param total the size of the list reported on this page, or -1 without a count
     * @param hidden whether GitHub kept an entry, or a part of one, from us
     * @param answer the whole answer, for what it says beside the list
     */
    public record ListPage<T>(Grant grant, List<T> items, int total, boolean hidden, JsonNode answer) {}

    /** Takes one page outside a transaction. A stop ends the read, null goes on. */
    @FunctionalInterface
    public interface PageReader<T> {
        @Nullable
        Stop read(ListPage<T> page);
    }

    /** Reads a list of a repository by its stored name. Every page must be of the stored repository. */
    public <T> ListRead<T> repositoryList(
            Grant grant, Repository repository, String document, String field, Page size, Class<T> type) {
        var path =
                GitHubRepositoryNameParser.parse(repository.getNameWithOwner()).orElse(null);
        if (path == null) return new Incomplete<>(List.of(), Stop.UNREADABLE);
        return list(
                grant,
                ListQuery.nodes(document, "repository." + field, type)
                        .of("repository.databaseId", repository.getNativeId())
                        .endingAtLimit(),
                new Arguments(Map.of("owner", path.owner(), "name", path.name()), Map.of(), size));
    }

    /**
     * Reads all pages before the caller writes. It writes what the whole list proves with the grant that it gave here,
     * so a token that was renewed meanwhile refuses that write.
     */
    public <T> ListRead<T> list(Grant grant, ListQuery<T> query, Arguments args) {
        var items = new ArrayList<T>();
        var stop = pages(grant, query, args, page -> {
            items.addAll(page.items());
            return null;
        });
        return stop == null ? new Whole<>(items) : new Incomplete<>(items, stop);
    }

    /**
     * Continues a list whose first page came with another answer.
     *
     * @param first the entries of that page, with null for a hidden one
     * @param endStated whether it said if more pages follow. The generated {@code GHPageInfo} reads a missing flag as
     *     {@code false}
     */
    public <T> ListRead<T> rest(
            Grant grant,
            ListQuery<T> query,
            Arguments args,
            List<? extends @Nullable T> first,
            boolean endStated,
            @Nullable GHPageInfo info) {
        var items = new ArrayList<T>();
        for (var entry : first) if (entry != null) items.add(entry);
        boolean hidden = items.size() < first.size();
        if (info == null || !endStated) return new Incomplete<>(items, Stop.UNREADABLE);
        Stop stop = null;
        if (info.getHasNextPage()) {
            String cursor = info.getEndCursor();
            if (cursor == null || cursor.isBlank()) return new Incomplete<>(items, Stop.UNREADABLE);
            var text = new HashMap<>(args.text());
            text.put("after", cursor);
            var more = new Arguments(Map.copyOf(text), args.numbers(), args.first(), args.timeout());
            stop = pages(grant, query, more, page -> {
                items.addAll(page.items());
                return null;
            });
        }
        if (stop == null && hidden) stop = Stop.HIDDEN_ENTRY;
        return stop == null ? new Whole<>(items) : new Incomplete<>(items, stop);
    }

    /**
     * Continues a list whose first page came with its parent. An error there counts as it does on a page of its own.
     *
     * @param query a list below the field that {@code parent} read
     * @param first the entries of that page, with null for a hidden one
     */
    public <T> ListRead<T> rest(
            Grant grant,
            ListQuery<T> query,
            Arguments args,
            Read<?> parent,
            List<? extends @Nullable T> first,
            @Nullable GHPageInfo info) {
        var error = errorOn(query, parent.unanswered());
        if (error == Stop.UNREADABLE) return new Incomplete<>(List.of(), error);
        boolean endStated =
                at(parent.answer(), query.field()).at("/pageInfo/hasNextPage").isBoolean();
        var read = rest(grant, query, args, first, endStated, info);
        return read instanceof Whole<T>(var items) && error != null ? new Incomplete<>(items, error) : read;
    }

    /**
     * What an error of GitHub says of a list that came with entries.
     *
     * @return {@link Stop#UNREADABLE} if nothing of the list counts, {@link Stop#HIDDEN_ENTRY} if an entry is hidden
     */
    private static @Nullable Stop errorOn(ListQuery<?> query, List<Gap> unanswered) {
        boolean hidden = false;
        for (var gap : unanswered) {
            // An error on the list or around it leaves the entries that came with it unproven.
            if (query.field().equals(gap.path()) || query.field().startsWith(gap.path() + ".")) return Stop.UNREADABLE;
            if (!gap.path().startsWith(query.field() + ".")) continue;
            // Never repeat a page only because GitHub hides one of its entries.
            if (!gap.path().startsWith(query.field() + "." + query.entries() + "[")) return Stop.UNREADABLE;
            hidden = true;
        }
        return hidden ? Stop.HIDDEN_ENTRY : null;
    }

    /**
     * Hands on each page before it asks for the next one, for a list that is stored page by page. A token that was
     * renewed meanwhile reads the next page, and a reconnect ends the read.
     *
     * @return why the list is not whole, or null after its last page
     */
    public <T> @Nullable Stop pages(Grant grant, ListQuery<T> query, Arguments args, PageReader<T> reader) {
        long workspace = grant.connection().workspaceId();
        var stop = readPages(grant, query, args, reader);
        if (stop != null)
            log.warn("Incomplete GitHub list: field={}, workspaceId={}, reason={}", query.field(), workspace, stop);
        return stop;
    }

    private <T> @Nullable Stop readPages(Grant start, ListQuery<T> query, Arguments args, PageReader<T> reader) {
        long workspace = start.connection().workspaceId();
        var grant = start;
        var text = new HashMap<>(args.text());
        var cursors = new HashSet<@Nullable String>();
        cursors.add(text.get("after"));
        int received = 0;
        int attempt = 0;
        boolean hidden = false;
        // A repeat counts too, so that a list never takes more requests than this.
        for (int request = 0; request < MAX_PAGINATION_PAGES; request++) {
            if (Thread.currentThread().isInterrupted()) return Stop.CANCELLED;
            grant = next(grant);
            var arguments = new Arguments(Map.copyOf(text), args.numbers(), args.first(), args.timeout());
            var page = page(content.read(grant, query.document(), arguments, query.waiter()), query);
            if (page instanceof Unanswered<T>(var reason, var parent)) {
                if (parent && (reason == Failure.NOT_FOUND || reason == Failure.FORBIDDEN)) return Stop.NOT_VISIBLE;
                var failure = classify(workspace, reason);
                if (query.stopsAtLimit() && failure.category() == Category.RATE_LIMITED) {
                    // Keep the pause before the next list.
                    coordinator.handleFinalGraphQlFailure(failure, query.field(), "workspaceId", workspace, log);
                    return Stop.RATE_LIMITED;
                }
                if (again(query.field(), query.waiter(), failure, attempt++, grant)) continue;
                if (Thread.currentThread().isInterrupted()) return Stop.CANCELLED;
                return failure.category() == Category.RATE_LIMITED ? Stop.RATE_LIMITED : Stop.FAILED;
            }
            if (page instanceof Stopped<T>(var stop)) return stop;
            var read = (Answered<T>) page;
            hidden |= read.hidden();
            received += read.size();
            var stop = reader.read(new ListPage<>(grant, read.items(), read.total(), read.hidden(), read.answer()));
            if (stop != null) return stop;
            if (read.next() == null) {
                GraphQlConnectionOverflowDetector.checkPaginated(
                        query.field(), received, read.total(), false, query.document());
                if (hidden) return Stop.HIDDEN_ENTRY;
                return query.counted() && received != read.total() ? Stop.UNREADABLE : null;
            }
            if (!cursors.add(read.next())) return Stop.UNREADABLE;
            text.put("after", read.next());
            attempt = 0;
        }
        return Stop.UNREADABLE;
    }

    private sealed interface PageAnswer<T> {}

    /** @param parent whether GitHub refused the resource that holds the list, and not the whole request */
    private record Unanswered<T>(Reason reason, boolean parent) implements PageAnswer<T> {}

    private record Stopped<T>(Stop stop) implements PageAnswer<T> {}

    /**
     * @param size the entries of the page, also those that GitHub hid
     * @param next the cursor of the next page, or null after the last one
     */
    private record Answered<T>(
            List<T> items,
            int size,
            int total,
            boolean hidden,
            @Nullable String next,
            JsonNode answer) implements PageAnswer<T> {}

    private <T> PageAnswer<T> page(GitHubContent.Answer answer, ListQuery<T> query) {
        if (answer instanceof GitHubContent.Failed(var reason, var path))
            return new Unanswered<>(reason, query.asksFor(path));
        var data = (GitHubContent.Data) answer;
        try {
            var root = model.mapper().readTree(data.text());
            var owner = query.owner();
            if (owner != null && !owner.isIn(root)) return new Stopped<>(Stop.OTHER_RESOURCE);
            var connection = at(root, query.field());
            if (connection.isNull() || connection.isMissingNode()) {
                for (var gap : data.unanswered())
                    if (query.field().equals(gap.path()) || query.field().startsWith(gap.path() + "."))
                        return new Unanswered<>(gap.reason(), query.asksFor(gap.path()));
                var parent = at(root, query.parent());
                return new Stopped<>(parent.isNull() || parent.isMissingNode() ? Stop.NOT_VISIBLE : Stop.UNREADABLE);
            }
            var error = errorOn(query, data.unanswered());
            if (error == Stop.UNREADABLE) return new Stopped<>(error);
            boolean hidden = error != null;
            var entries = connection.path(query.entries());
            var more = connection.at("/pageInfo/hasNextPage");
            var cursor = connection.at("/pageInfo/endCursor");
            if (!entries.isArray() || !more.isBoolean()) return new Stopped<>(Stop.UNREADABLE);
            boolean last = !more.booleanValue();
            if (!last && (!cursor.isString() || cursor.stringValue().isBlank())) return new Stopped<>(Stop.UNREADABLE);
            var items = new ArrayList<T>();
            for (var entry : entries) {
                if (entry.isNull()) hidden = true;
                else if (entry.isObject()) items.add(model.mapper().treeToValue(entry, query.type()));
                else return new Stopped<>(Stop.UNREADABLE);
            }
            return new Answered<>(
                    items,
                    entries.size(),
                    connection.path("totalCount").asInt(-1),
                    hidden,
                    last ? null : cursor.stringValue(),
                    root);
        } catch (JacksonException unreadable) {
            coordinator.handleFinalGraphQlFailure(
                    ClassificationResult.of(Category.UNKNOWN, "Unreadable GitHub page"),
                    query.field(),
                    "document",
                    query.document(),
                    log);
            return new Stopped<>(Stop.UNREADABLE);
        }
    }

    private static JsonNode at(JsonNode root, String path) {
        return root.at("/" + path.replace('.', '/'));
    }

    /** Waits and says whether to ask again. The inbox does not wait for a new limit: its delivery comes back later. */
    private boolean again(String field, Waiter waiter, ClassificationResult failure, int attempt, Grant grant) {
        boolean waits = waiter == Waiter.SYNC || failure.category() != Category.RATE_LIMITED;
        return waits
                && coordinator.handleGraphQlClassification(new GraphQlClassificationContext(
                        failure,
                        attempt,
                        3,
                        field,
                        "workspaceId",
                        grant.connection().workspaceId(),
                        log));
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
