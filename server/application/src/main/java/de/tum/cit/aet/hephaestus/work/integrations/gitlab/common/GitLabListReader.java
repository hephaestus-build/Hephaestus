package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.spi.ListRead;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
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
     */
    public record Query<T>(
            String document,
            Map<String, Object> variables,
            String parentPath,
            String parentId,
            String list,
            Function<Map<String, Object>, T> entry) {}

    /**
     * The whole list whose first page is in {@code response}, the answer that also holds the parent at
     * {@code parentPath}. An error of another item in that answer does not count.
     */
    public <T> ListRead<T> startingWith(
            ClientGraphQlResponse response, String parentPath, Long workspaceId, Query<T> query) {
        var read = new Read<>(query);
        String first = parentPath + "." + query.list();
        Stop stop = read.add(response, response.field(first).getErrors(), first);
        return read.finish(stop != null || read.ended ? stop : follow(workspaceId, read));
    }

    /** The entries of a whole list, or null: a writer keeps what is stored when it gets no list. */
    public static <T> @Nullable List<T> wholeOrNull(ListRead<T> read) {
        return read instanceof ListRead.Whole<T>(List<T> items) ? items : null;
    }

    /** Reads the pages after the first. Null when the list ended. */
    private <T> @Nullable Stop follow(Long workspaceId, Read<T> read) {
        Query<T> query = read.query;
        String path = query.parentPath() + "." + query.list();
        try {
            HttpGraphQlClient client = clients.forScope(workspaceId, properties.graphqlTimeout());
            for (int page = 0; page < GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
                clients.waitIfRateLimitLow(workspaceId);
                var request = client.documentName(query.document())
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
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
        private final List<T> items = new ArrayList<>();
        private final Set<String> cursors = new HashSet<>();
        private int listed;
        private boolean hidden;
        private boolean ended;
        private String cursor = "";

        private Read(Query<T> query) {
            this.query = query;
        }

        /** Adds the page at {@code path}. Returns why the list cannot go on after it, or null. */
        @SuppressWarnings("unchecked")
        private @Nullable Stop add(ClientGraphQlResponse response, List<ResponseError> errors, String path) {
            String entries = path + ".nodes[";
            if (!errors.stream().allMatch(error -> error.getPath().startsWith(entries))) return Stop.FAILED;
            if (!(response.field(path + ".nodes").getValue() instanceof List<?> nodes)
                    || !(response.field(path + ".pageInfo.hasNextPage").getValue() instanceof Boolean more)) {
                return Stop.UNREADABLE;
            }
            for (int index = 0; index < nodes.size(); index++) {
                if (nodes.get(index) instanceof Map<?, ?> node
                        && response.field(entries + index + "]").getErrors().isEmpty()) {
                    items.add(query.entry().apply((Map<String, Object>) node));
                } else {
                    hidden = true;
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

        private ListRead<T> finish(@Nullable Stop stop) {
            Stop reason = stop == null && hidden ? Stop.HIDDEN_ENTRY : stop;
            if (reason == null) return new ListRead.Whole<>(items);
            log.warn(
                    "GitLab list is incomplete: document={}, parent={}, reason={}, read={}",
                    query.document(),
                    query.parentId(),
                    reason,
                    items.size());
            return new ListRead.Incomplete<>(items, Objects.requireNonNull(reason));
        }
    }
}
