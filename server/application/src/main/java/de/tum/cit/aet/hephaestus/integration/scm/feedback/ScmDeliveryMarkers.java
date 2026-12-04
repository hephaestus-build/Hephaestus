package de.tum.cit.aet.hephaestus.integration.scm.feedback;

import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections;
import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebClients;
import java.io.Serial;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmDeliveryMarkers implements DeliveryMarkers {
    private static final Pattern TARGET = Pattern.compile("(github|gitlab):([1-9][0-9]*)([#!])([1-9][0-9]*)");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final String GITHUB_WORK = """
            query WorkDeliveryMarkerPage($owner: String!, $name: String!, $number: Int!, $after: String) {
                repository(owner: $owner, name: $name) {
                    databaseId
                    target: issueOrPullRequest(number: $number) {
                        __typename
                        %s
                    }
                }
            }
            """;
    private static final String GITHUB_COMMENTS = """
            comments(first: 100, after: $after) {
                pageInfo { hasNextPage endCursor }
                nodes { id body viewerDidAuthor }
            }
            """;
    private static final String GITHUB_REVIEW_COMMENTS = """
            query WorkDeliveryMarkerThreadPage($thread: ID!, $after: String) {
                node(id: $thread) {
                    ... on PullRequestReviewThread {
                        comments(first: 100, after: $after) {
                            pageInfo { hasNextPage endCursor }
                            nodes { id body state viewerDidAuthor }
                        }
                    }
                }
            }
            """;
    private final RepositoryRepository repositories;
    private final ActiveScmConnections connections;
    private final GitHubGraphQlClientProvider github;
    private final ObjectProvider<GitLabGraphQlClientProvider> gitlab;
    private final ObjectProvider<GitLabWebClients> gitlabWeb;

    @Override
    public Lookup find(long workspaceId, MarkerTarget target, String deliveryKey) {
        return lookup(read(workspaceId, target), deliveryKey);
    }

    static Lookup lookup(Read read, String deliveryKey) {
        if (read instanceof Incomplete incomplete) return new Unknown(incomplete.reason());
        var matches = ((Complete) read).markers().stream()
                .filter(marker -> !marker.draft() && marker.key().equals(deliveryKey))
                .distinct()
                .toList();
        if (matches.isEmpty()) return new Absent();
        var parts = matches.stream().map(Marker::part).filter(Objects::nonNull).toList();
        var first = matches.getFirst();
        if (new HashSet<>(parts).size() != matches.size()
                || matches.stream().anyMatch(marker ->
                        !Objects.equals(first.lane(), marker.lane()) || !Objects.equals(first.gen(), marker.gen())))
            return new Unknown("duplicate-key");
        var ordered = matches.stream()
                .sorted(Comparator.comparing((Marker marker) -> !"summary".equals(marker.part()))
                        .thenComparing(marker -> Objects.requireNonNull(marker.part())))
                .toList();
        return new Found(
                ordered.getFirst().nativeRef(),
                ordered.stream().map(marker -> Objects.requireNonNull(marker.part())).toList());
    }

    @Override
    public Read read(long workspaceId, MarkerTarget target) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            return new Incomplete("transaction-active");
        if (!(target instanceof WorkItem work)) return new Incomplete("no-binding");
        var address = TARGET.matcher(work.providerTarget());
        if (!address.matches()) return new Incomplete("no-binding");
        try {
            var kind = "github".equals(address.group(1)) ? IntegrationKind.GITHUB : IntegrationKind.GITLAB;
            boolean mergeRequest = "!".equals(address.group(3));
            if (kind == IntegrationKind.GITHUB && mergeRequest) return new Incomplete("no-binding");
            long repositoryId = Long.parseLong(address.group(2));
            int number = Integer.parseInt(address.group(4));
            var bindings = repositories.findMonitoredPaths(workspaceId, repositoryId, IdentityProviderType.from(kind));
            if (bindings.size() != 1) return new Incomplete("no-binding");
            var credential = connections.withReadOnlyToken(workspaceId)
                    .filter(connection -> connection.kind() == kind)
                    .orElseThrow(() -> new ReadFailure("no-binding"));
            var markers = new ArrayList<Marker>();
            if (kind == IntegrationKind.GITHUB)
                readGitHub(credential, bindings.getFirst(), repositoryId, number, markers);
            else readGitLab(credential, bindings.getFirst(), repositoryId, number, mergeRequest, markers);
            if (!connections.isCurrent(workspaceId, credential)) return new Incomplete("no-binding");
            return new Complete(List.copyOf(markers));
        } catch (ReadFailure failure) {
            return new Incomplete(failure.reason);
        } catch (RuntimeException failure) {
            return new Incomplete("read-failed");
        }
    }

    private void readGitHub(
            ActiveScm credential, String repositoryPath, long repositoryId, int number, List<Marker> markers) {
        var path = repositoryPath.split("/", -1);
        if (path.length != 2) throw new ReadFailure("no-binding");
        var client = github.forRestoreRead(credential);
        var variables = Map.<String, @Nullable Object>of("owner", path[0], "name", path[1], "number", number);
        String comments = GITHUB_WORK.formatted(
                "... on Issue {" + GITHUB_COMMENTS + "} ... on PullRequest {" + GITHUB_COMMENTS + "}");
        Map<?, ?> first = githubWork(client, comments, variables, null, repositoryId);
        Object type = first.get("__typename");
        if (!"Issue".equals(type) && !"PullRequest".equals(type)) throw new ReadFailure("incomplete-page");
        pages(
                after -> field(
                        after == null ? first : githubWork(client, comments, variables, after, repositoryId),
                        "comments"),
                "hasNextPage",
                "endCursor",
                comment -> addGitHub(comment, null, markers));
        if (!"PullRequest".equals(type)) return;
        String reviews = GITHUB_WORK.formatted("""
                ... on PullRequest {
                    reviews(first: 100, after: $after) {
                        pageInfo { hasNextPage endCursor }
                        nodes { id body state viewerDidAuthor }
                    }
                }
                """);
        pages(
                after -> field(githubWork(client, reviews, variables, after, repositoryId), "reviews"),
                "hasNextPage",
                "endCursor",
                review -> addGitHub(review, null, markers));
        String threads = GITHUB_WORK.formatted("""
                ... on PullRequest {
                    reviewThreads(first: 100, after: $after) {
                        pageInfo { hasNextPage endCursor }
                        nodes { id }
                    }
                }
                """);
        pages(
                after -> field(githubWork(client, threads, variables, after, repositoryId), "reviewThreads"),
                "hasNextPage",
                "endCursor",
                thread -> {
                    String threadRef = string(thread, "id");
                    pages(
                            after -> graphField(
                                    request(
                                            client,
                                            GITHUB_REVIEW_COMMENTS,
                                            Map.<String, @Nullable Object>of("thread", threadRef),
                                            "after",
                                            after),
                                    "node.comments"),
                            "hasNextPage",
                            "endCursor",
                            comment -> addGitHub(comment, threadRef, markers));
                });
    }

    private static Map<?, ?> githubWork(
            GraphQlClient client,
            String document,
            Map<String, @Nullable Object> variables,
            @Nullable String after,
            long nativeId) {
        var root = graphField(request(client, document, variables, "after", after), "repository");
        if (!Long.toString(nativeId).equals(String.valueOf(root.get("databaseId")))) throw new ReadFailure("no-binding");
        return field(root, "target");
    }

    private static void addGitHub(Map<?, ?> node, @Nullable String threadRef, List<Marker> markers) {
        add(
                string(node, "id"),
                threadRef,
                body(node),
                Boolean.TRUE.equals(node.get("viewerDidAuthor")),
                "PENDING".equals(node.get("state")),
                markers);
    }

    private void readGitLab(
            ActiveScm credential,
            String projectPath,
            long projectId,
            int number,
            boolean mergeRequest,
            List<Marker> markers) {
        var provider = gitlab.getIfAvailable();
        if (provider == null) throw new ReadFailure("no-binding");
        var client = provider.forRestoreRead(credential);
        String document = """
                query WorkDeliveryMarkerPage($project: ID!, $iid: String!, $before: String) {
                    currentUser { id }
                    project(fullPath: $project) {
                        id
                        target: %s(iid: $iid) {
                            notes(last: 100, before: $before) {
                                pageInfo { hasPreviousPage startCursor }
                                nodes { id body discussion { id } author { id } }
                            }
                        }
                    }
                }
                """.formatted(mergeRequest ? "mergeRequest" : "issue");
        var variables = Map.<String, @Nullable Object>of("project", projectPath, "iid", Integer.toString(number));
        // The noteable's flat notes connection includes the notes of its discussions and paginates across them.
        pages(
                before -> {
                    var response = request(client, document, variables, "before", before);
                    var project = graphField(response, "project");
                    if (!("gid://gitlab/Project/" + projectId).equals(project.get("id")))
                        throw new ReadFailure("no-binding");
                    String viewer = string(graphField(response, "currentUser"), "id");
                    var notes = field(field(project, "target"), "notes");
                    if (!(notes.get("nodes") instanceof List<?> nodes)) throw new ReadFailure("incomplete-page");
                    for (var value : nodes) {
                        if (!(value instanceof Map<?, ?> node)) throw new ReadFailure("incomplete-page");
                        boolean own = node.get("author") instanceof Map<?, ?> author && viewer.equals(author.get("id"));
                        String threadRef = node.get("discussion") instanceof Map<?, ?> discussion
                                        && discussion.get("id") instanceof String id
                                ? id
                                : null;
                        add(string(node, "id"), threadRef, body(node), own, false, markers);
                    }
                    return notes;
                },
                "hasPreviousPage",
                "startCursor",
                note -> {});
        if (mergeRequest) readGitLabDrafts(credential, projectId, number, markers);
    }

    private void readGitLabDrafts(ActiveScm credential, long projectId, int number, List<Marker> markers) {
        if (!(credential.config() instanceof ConnectionConfig.GitLabConfig config) || credential.bearer() == null)
            throw new ReadFailure("no-binding");
        var uri = UriComponentsBuilder.fromUriString(config.serverUrl())
                .pathSegment("api", "v4", "projects", Long.toString(projectId), "merge_requests", Integer.toString(number), "draft_notes")
                .build()
                .toUri();
        var rows = gitlabWeb.getObject().builder().build().get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(Objects.requireNonNull(credential.bearer()).token()))
                .retrieve()
                .bodyToMono(JsonNode.class)
                .block(REQUEST_TIMEOUT);
        if (rows == null || !rows.isArray()) throw new ReadFailure("incomplete-page");
        for (var draft : rows) {
            if (!draft.path("id").isIntegralNumber() || !draft.path("note").isString())
                throw new ReadFailure("incomplete-page");
            String id = "gitlab-draft:" + projectId + ":" + number + ":" + draft.path("id").asLong();
            add(id, null, draft.path("note").asString(), true, true, markers);
        }
    }

    private static void add(
            String nativeRef, @Nullable String threadRef, String body, boolean own, boolean draft, List<Marker> markers) {
        var parsed = DeliveryKeys.trailingWorkMarkers(body);
        if (parsed.isEmpty()) return;
        if (!own || parsed.size() > 1) throw new ReadFailure("unverified-marker");
        var marker = parsed.getFirst();
        boolean anchored = marker.part().startsWith("line-") || marker.part().startsWith("file-");
        markers.add(new Marker(
                marker.key(), nativeRef, anchored ? threadRef : null, marker.lane(), marker.gen(), marker.part(),
                null, List.of(), draft));
    }

    static void pages(
            Function<@Nullable String, Map<?, ?>> load,
            String hasMore,
            String cursorField,
            Consumer<Map<?, ?>> consume) {
        var visited = new HashSet<String>();
        String cursor = null;
        while (true) {
            var page = load.apply(cursor);
            if (!(page.get("pageInfo") instanceof Map<?, ?> info) || !(page.get("nodes") instanceof List<?> nodes))
                throw new ReadFailure("incomplete-page");
            for (var value : nodes) {
                if (!(value instanceof Map<?, ?> node)) throw new ReadFailure("incomplete-page");
                consume.accept(node);
            }
            if (Boolean.FALSE.equals(info.get(hasMore))) return;
            if (!Boolean.TRUE.equals(info.get(hasMore))) throw new ReadFailure("incomplete-page");
            cursor = string(info, cursorField);
            if (!visited.add(cursor)) throw new ReadFailure("incomplete-page");
        }
    }

    private static ClientGraphQlResponse request(
            GraphQlClient client,
            String document,
            Map<String, @Nullable Object> variables,
            String cursorField,
            @Nullable String cursor) {
        var request = client.document(document).variables(variables);
        if (cursor != null) request.variable(cursorField, cursor);
        var response = request.execute().block(REQUEST_TIMEOUT);
        if (response == null || !response.isValid() || !response.getErrors().isEmpty())
            throw new ReadFailure("incomplete-page");
        return response;
    }

    private static Map<?, ?> graphField(ClientGraphQlResponse response, String path) {
        if (response.field(path).getValue() instanceof Map<?, ?> value) return value;
        throw new ReadFailure("incomplete-page");
    }

    private static Map<?, ?> field(Map<?, ?> source, String field) {
        if (source.get(field) instanceof Map<?, ?> value) return value;
        throw new ReadFailure("incomplete-page");
    }

    private static String string(Map<?, ?> source, String field) {
        if (source.get(field) instanceof String value && !value.isBlank()) return value;
        throw new ReadFailure("incomplete-page");
    }

    private static String body(Map<?, ?> node) {
        if (node.get("body") instanceof String text) return text;
        throw new ReadFailure("incomplete-page");
    }

    private static final class ReadFailure extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final String reason;

        private ReadFailure(String reason) {
            super(reason);
            this.reason = reason;
        }
    }
}
