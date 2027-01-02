package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

/**
 * Reads a list of GitLab's GraphQL API to its end. A list is whole only when each page belongs to the expected parent,
 * names every entry, and the last page says that no more follow. A lost run, an ended connection and a write conflict
 * pass through as exceptions.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabListReader {

    private static final Logger log = LoggerFactory.getLogger(GitLabListReader.class);

    private final GitLabGraphQlClientProvider clients;
    private final GitLabGraphQlResponseHandler responses;
    private final GitLabSyncProperties properties;

    public GitLabListReader(
            GitLabGraphQlClientProvider clients,
            GitLabGraphQlResponseHandler responses,
            GitLabSyncProperties properties) {
        this.clients = clients;
        this.responses = responses;
        this.properties = properties;
    }

    /**
     * A list of one parent.
     *
     * @param document   the query of one page, with the variables {@code first} and {@code after}
     * @param parentPath where an answer of the query holds the parent, with its {@code id}
     * @param parentId   GitLab's global ID of the parent. A query names the parent by path or number, which can belong
     *                   to another one now.
     * @param list       the list's field in the parent
     * @param entry      reads an entry, or returns null for one that lacks what names it. That one counts as hidden.
     */
    public record Query<T>(
            String document,
            Map<String, Object> variables,
            String parentPath,
            String parentId,
            String list,
            int pageSize,
            Function<Map<String, Object>, @Nullable T> entry) {

        public Query(
                String document,
                Map<String, Object> variables,
                String parentPath,
                String parentId,
                String list,
                Function<Map<String, Object>, @Nullable T> entry) {
            this(document, variables, parentPath, parentId, list, GitLabSyncConstants.LARGE_PAGE_SIZE, entry);
        }
    }

    /**
     * One page of a list.
     *
     * @param response the answer, for what it says about the parent
     * @param entries  the entries that GitLab gave. It can hide some.
     */
    public record Page<T>(ClientGraphQlResponse response, List<T> entries) {}

    /**
     * The whole list whose first page is in {@code response}, the answer that also holds the parent at
     * {@code parentPath}. An error of another item in that answer does not count.
     */
    public <T> ListRead<T> startingWith(
            ClientGraphQlResponse response, String parentPath, Long workspaceId, Query<T> query) {
        var read = new Read<>(query);
        String first = parentPath + "." + query.list();
        Stop stop = read.add(response, response.field(first).getErrors(), first);
        var items = new ArrayList<>(read.page);
        if (stop == null && !read.ended) {
            stop = follow(workspaceId, read, () -> query, (none, page) -> items.addAll(page.entries()));
        }
        return answer(items, read.stopped(stop));
    }

    /** The list, read from its first page. */
    public <T> ListRead<T> read(Long workspaceId, Query<T> query) {
        var items = new ArrayList<T>();
        return answer(items, eachPage(workspaceId, query, () -> query, (none, page) -> items.addAll(page.entries())));
    }

    /**
     * Reads a list from its first page and hands on each page before it asks for the next. A caller that also removes
     * what the list no longer names does so only when the answer is null.
     *
     * @param before taken before each request. What a page may write depends on the moment its read began.
     * @param store  gets that and the page. An exception from it ends the read.
     * @return why the list is incomplete, or null when each entry was handed on
     */
    public <T, B> @Nullable Stop eachPage(
            Long workspaceId, Query<T> query, Supplier<B> before, BiConsumer<B, Page<T>> store) {
        var read = new Read<>(query);
        return read.stopped(follow(workspaceId, read, before, store));
    }

    private static <T> ListRead<T> answer(List<T> items, @Nullable Stop stop) {
        return stop == null ? new ListRead.Whole<>(items) : new ListRead.Incomplete<>(items, stop);
    }

    /** What the sync of a project's or a group's own list reports: an incomplete one stays due. */
    public static SyncResult resultOf(@Nullable Stop stop, int count) {
        if (stop == null) return SyncResult.completed(count);
        return stop == Stop.RATE_LIMITED || stop == Stop.CANCELLED
                ? SyncResult.abortedRateLimit(count)
                : SyncResult.abortedError(count);
    }

    /** The entries of a whole list, or null: a writer keeps what is stored when it gets no list. */
    public static <T> @Nullable List<T> wholeOrNull(ListRead<T> read) {
        return read instanceof ListRead.Whole<T>(List<T> items) ? items : null;
    }

    /** Reads on from the cursor of {@code read}. Null when the list ended. */
    private <T, B> @Nullable Stop follow(
            Long workspaceId, Read<T> read, Supplier<B> before, BiConsumer<B, Page<T>> store) {
        Query<T> query = read.query;
        String path = query.parentPath() + "." + query.list();
        try {
            HttpGraphQlClient client = clients.forScope(workspaceId, properties.extendedGraphqlTimeout());
            for (int page = 0; page < GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
                if (page > 0) Thread.sleep(properties.paginationThrottle().toMillis());
                clients.waitIfRateLimitLow(workspaceId);
                B begun = before.get();
                var request = client.documentName(query.document())
                        .variable(
                                "first",
                                GitLabSyncConstants.adaptPageSize(
                                        query.pageSize(), clients.getRateLimitRemaining(workspaceId)))
                        .variable("after", read.cursor);
                for (var variable : query.variables().entrySet()) {
                    request = request.variable(variable.getKey(), variable.getValue());
                }
                ClientGraphQlResponse response = ScmGraphQlRead.execute(request);
                if (response == null) return Stop.FAILED;
                ProviderReply reply = responses.errorIn(response);
                if (reply instanceof ProviderReply.Throttled) return Stop.RATE_LIMITED;
                if (response.field(query.parentPath()).getValue() == null) {
                    return reply == null ? Stop.NOT_VISIBLE : stopFor(reply);
                }
                if (!query.parentId()
                        .equals(response.field(query.parentPath() + ".id").getValue())) return Stop.UNREADABLE;
                Stop stop = read.add(response, response.getErrors(), path);
                if (read.readable) store.accept(begun, new Page<>(response, read.page));
                if (stop != null || read.ended) return stop;
            }
            return Stop.UNREADABLE;
        } catch (SyncRunLostException | ConnectionEndedException | ConcurrencyFailureException passed) {
            throw passed;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Stop.CANCELLED;
        } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) return Stop.CANCELLED;
            if (failure instanceof ProviderReply.ThrottleException) return Stop.RATE_LIMITED;
            log.warn("Read of a GitLab list failed: scopeId={}, document={}", workspaceId, query.document(), failure);
            var refusal = ProviderReply.refusalOf(failure);
            return refusal == null
                    ? Stop.FAILED
                    : stopFor(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now()));
        }
    }

    private static Stop stopFor(ProviderReply reply) {
        return switch (reply) {
            case ProviderReply.NotFound(), ProviderReply.Forbidden() -> Stop.NOT_VISIBLE;
            case ProviderReply.Throttled ignored -> Stop.RATE_LIMITED;
            case ProviderReply.AuthLost(), ProviderReply.Ok() -> Stop.FAILED;
            case ProviderReply.Failed ignored -> Stop.FAILED;
        };
    }

    private static final class Read<T> {
        private final Query<T> query;
        private List<T> page = List.of();
        private final Set<String> cursors = new HashSet<>();
        private int listed;
        private boolean hidden;
        private boolean readable;
        private boolean ended;
        private @Nullable String cursor;

        private Read(Query<T> query) {
            this.query = query;
        }

        /** Takes the page at {@code path}. Returns why the list cannot go on after it, or null. */
        @SuppressWarnings("unchecked")
        private @Nullable Stop add(ClientGraphQlResponse response, List<ResponseError> errors, String path) {
            readable = false;
            page = List.of();
            String entries = path + ".nodes[";
            if (!errors.stream().allMatch(error -> error.getPath().startsWith(entries))) return Stop.FAILED;
            // An error can name an entry that the answer leaves out.
            hidden |= !errors.isEmpty();
            if (!(response.field(path + ".nodes").getValue() instanceof List<?> nodes)
                    || !(response.field(path + ".pageInfo.hasNextPage").getValue() instanceof Boolean more)) {
                return Stop.UNREADABLE;
            }
            readable = true;
            page = new ArrayList<>(nodes.size());
            for (int index = 0; index < nodes.size(); index++) {
                T entry = nodes.get(index) instanceof Map<?, ?> node
                                && response.field(entries + index + "]")
                                        .getErrors()
                                        .isEmpty()
                        ? query.entry().apply((Map<String, Object>) node)
                        : null;
                if (entry == null) {
                    hidden = true;
                } else {
                    page.add(entry);
                }
            }
            listed += nodes.size();
            // GitLab can count more than its last page says. One page more shows whether it hides entries or missed
            // some.
            boolean missed = !nodes.isEmpty()
                    && response.field(path + ".count").getValue() instanceof Number count
                    && count.intValue() > listed;
            if (!more && !missed) {
                ended = true;
                return null;
            }
            // An empty page that promises more names no entry of it.
            if (nodes.isEmpty()
                    || !(response.field(path + ".pageInfo.endCursor").getValue() instanceof String next)
                    || next.isBlank()
                    || !cursors.add(next)) return Stop.UNREADABLE;
            cursor = next;
            return null;
        }

        /** Why the list is incomplete, given what ended its pages. */
        private @Nullable Stop stopped(@Nullable Stop stop) {
            Stop reason = stop == null && hidden ? Stop.HIDDEN_ENTRY : stop;
            if (reason == null) return null;
            log.warn(
                    "GitLab list is incomplete: document={}, parent={}, reason={}, listed={}",
                    query.document(),
                    query.parentId(),
                    reason,
                    listed);
            return reason;
        }
    }
}
