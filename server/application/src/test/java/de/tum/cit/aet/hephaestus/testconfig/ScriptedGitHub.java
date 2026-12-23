package de.tum.cit.aet.hephaestus.testconfig;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * GitHub's GraphQL endpoint as a script behind the application's own client: the client, its document loading,
 * variables and headers stay real, and only the HTTP exchange answers from here, through default codecs. It holds
 * the comment threads of every pull request a test writes to, keyed by repository and number, so tests that share
 * a context never read each other's comments. A document it has no answer for fails as a GraphQL error, as a
 * refusing provider does.
 */
public final class ScriptedGitHub {

    private static final Pattern OPERATION = Pattern.compile("^\\s*(?:query|mutation)\\s+(\\w+)", Pattern.MULTILINE);

    private static final String COMMENT_ID = "IC_";

    private final ScriptedCommentThreads threads = new ScriptedCommentThreads(COMMENT_ID);
    private final Map<String, PendingReview> reviews = new ConcurrentHashMap<>();
    private final Map<String, String> heads = new ConcurrentHashMap<>();
    private final Map<String, Long> restoreRepositories = new ConcurrentHashMap<>();
    private final Map<String, Long> personComments = new ConcurrentHashMap<>();
    private final Map<String, String> lostAnswers = new ConcurrentHashMap<>();
    private final Set<String> refusedTokens = ConcurrentHashMap.newKeySet();
    private final Set<Long> readableRepositories = ConcurrentHashMap.newKeySet();
    private final Set<String> people = ConcurrentHashMap.newKeySet();
    private final Set<String> unknownAccounts = ConcurrentHashMap.newKeySet();
    private final Map<Long, String> accounts = new ConcurrentHashMap<>();
    private final Map<String, Project> projects = new ConcurrentHashMap<>();

    private record Project(long id, String issueTitle) {}

    private record PendingReview(String parent, String id, String body, String commit, AtomicBoolean submitted) {
        PendingReview withBody(String edited) {
            return new PendingReview(parent, id, edited, commit, submitted);
        }

        Map<String, Object> fields() {
            return Map.of(
                    "id",
                    id,
                    "body",
                    body,
                    "state",
                    submitted.get() ? "COMMENTED" : "PENDING",
                    "viewerDidAuthor",
                    true,
                    "commit",
                    Map.of("oid", commit),
                    "url",
                    "https://github.com/review/" + id,
                    "comments",
                    Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));
        }
    }

    private final JsonMapper json = JsonMapper.builder().build();

    public ScriptedCommentThreads threads() {
        return threads;
    }

    /**
     * Sets a pull request's head on GitHub, as a push does, whether or not a webhook tells this server. A pull request
     * with no head set answers its head read as an error, as an unreachable provider does.
     */
    public void head(String nameWithOwner, int number, @Nullable String sha) {
        if (sha == null) heads.remove(pullRequest(nameWithOwner, number));
        else heads.put(pullRequest(nameWithOwner, number), sha);
    }

    /** A person's comment on a pull request, with the database id that a review command names it by. */
    public void personComment(String nameWithOwner, int number, long databaseId, String body) {
        String id = "IC_person_" + databaseId;
        personComments.put(id, databaseId);
        threads.publish(pullRequest(nameWithOwner, number), id, body);
    }

    /**
     * GitHub carries out the next {@code operation} on a review of this pull request, and its answer
     * never arrives. Keyed by pull request, so tests that share a context never lose each other's.
     */
    public void loseNextAnswer(String operation, String nameWithOwner, int number) {
        lostAnswers.put(pullRequest(nameWithOwner, number), operation);
    }

    /** GitHub answers every request that carries this token with 401, as it does for a revoked one. */
    public void refuseToken(String token) {
        refusedTokens.add("Bearer " + token);
    }

    /** Every accepted token reads this repository. GitHub names every other one as missing. */
    public void readableRepository(long repositoryId) {
        readableRepositories.add(repositoryId);
    }

    public void restoreRepository(String nameWithOwner, long repositoryId) {
        restoreRepositories.put(nameWithOwner, repositoryId);
    }

    /** The node id GitHub gives a pull request, and the thread its comments are kept under. */
    public static String pullRequest(String nameWithOwner, int number) {
        return "PR_" + nameWithOwner + "#" + number;
    }

    /** GitHub names this account as a person. It names every other one as an organization. */
    public void person(String login) {
        people.add(login);
    }

    /** GitHub has no account with this name. */
    public void unknownAccount(String login) {
        unknownAccounts.add(login);
    }

    /** GitHub knows this account by this login from now on, and by no earlier one. */
    public void account(long id, String login) {
        accounts.put(id, login);
    }

    /** GitHub no longer has an account with this ID. */
    public void deleteAccount(long id) {
        accounts.remove(id);
    }

    /** Every accepted token reads this repository with its one open issue and no pull request. */
    public void repository(String nameWithOwner, long id, String issueTitle) {
        projects.put(nameWithOwner, new Project(id, issueTitle));
    }

    /**
     * Answers the GraphQL endpoint, and the REST reads that check a token: its account, the account of a workspace, and
     * a monitored repository. Every other request passes on.
     */
    public ExchangeFilterFunction answers() {
        return (request, next) -> {
            // A client that names its server later gives an address without a host here.
            if (!"api.github.com".equals(request.url().getHost())) return next.exchange(request);
            String path = request.url().getPath();
            if (path.equals("/graphql")) return exchange(request);
            String authorization = request.headers().getFirst(HttpHeaders.AUTHORIZATION);
            boolean checksToken =
                    path.matches("/user(/\\d+)?") || path.startsWith("/users/") || path.matches("/repositories/\\d+");
            if (!checksToken || authorization == null) return next.exchange(request);
            if (refusedTokens.contains(authorization)) return empty(HttpStatus.UNAUTHORIZED);
            if (path.equals("/user")) return ok(Map.of("id", 1, "type", "User"));
            if (path.startsWith("/user/")) {
                long id = Long.parseLong(path.substring("/user/".length()));
                String login = accounts.get(id);
                return login == null
                        ? empty(HttpStatus.NOT_FOUND)
                        : ok(Map.of("id", id, "login", login, "type", "Organization"));
            }
            if (path.startsWith("/users/")) {
                String login = path.substring("/users/".length());
                if (unknownAccounts.contains(login)) return empty(HttpStatus.NOT_FOUND);
                long id = accounts.entrySet().stream()
                        .filter(account -> account.getValue().equals(login))
                        .map(Map.Entry::getKey)
                        .findFirst()
                        .orElse(9_000L);
                return ok(Map.of("id", id, "type", people.contains(login) ? "User" : "Organization"));
            }
            long repositoryId = Long.parseLong(path.substring("/repositories/".length()));
            return readableRepositories.contains(repositoryId)
                    ? ok(Map.of("id", repositoryId))
                    : empty(HttpStatus.NOT_FOUND);
        };
    }

    /** The client of the application with the answers of one test in place of this script. */
    public static HttpGraphQlClient answering(HttpGraphQlClient client, ExchangeFunction github) {
        // The first filter of the client puts in the token. The script comes after it.
        return client.mutate()
                .webClient(builder ->
                        builder.filters(filters -> filters.add(1, (request, next) -> github.exchange(request))))
                .build();
    }

    private Mono<ClientResponse> ok(Map<String, Object> body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .body(json.writeValueAsString(body))
                .build());
    }

    private static Mono<ClientResponse> empty(HttpStatus status) {
        return Mono.just(ClientResponse.create(status).build());
    }

    private Mono<ClientResponse> exchange(ClientRequest request) {
        if (refusedTokens.contains(
                Objects.requireNonNullElse(request.headers().getFirst(HttpHeaders.AUTHORIZATION), "")))
            return empty(HttpStatus.UNAUTHORIZED);
        return body(request).map(body -> {
            JsonNode document = json.readTree(body);
            var matcher = OPERATION.matcher(document.path("query").asString());
            String operation = matcher.find() ? matcher.group(1) : "";
            Object answer = answer(operation, document.path("variables"));
            var review = reviews.get(document.path("variables").path("reviewId").asString(""));
            if (review != null && lostAnswers.remove(review.parent(), operation))
                throw new IllegalStateException("connection reset after GitHub carried out " + operation);
            return ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .body(json.writeValueAsString(answer))
                    .build();
        });
    }

    private Object answer(String operation, JsonNode variables) {
        return switch (operation) {
            case "WorkDeliveryMarkerPage" -> restorePage(variables);
            case "GetRepository", "GetRepositoryIssueCount", "GetRepositoryIssues" -> project(path(variables));
            case "GetRepositoryPullRequestLatestUpdate" ->
                data(Map.of("repository", Map.of("pullRequests", Map.of("totalCount", 0, "nodes", List.of()))));
            case "GetPullRequestNodeId" ->
                data(Map.of(
                        "repository",
                        Map.of("pullRequest", Map.of("id", pullRequest(path(variables), number(variables))))));
            case "CommandReplies" -> {
                var comments = threads.on(variables.path("id").asString()).stream()
                        .map(comment -> {
                            Long person = personComments.get(comment.id());
                            var node = new LinkedHashMap<String, Object>();
                            node.put("id", comment.id());
                            if (person != null) node.put("fullDatabaseId", Long.toString(person));
                            node.put("body", comment.body());
                            node.put("viewerDidAuthor", person == null);
                            return node;
                        })
                        .toList();
                yield data(Map.of(
                        "node",
                        Map.of("comments", Map.of("nodes", comments, "pageInfo", Map.of("hasNextPage", false)))));
            }
            case "AddPullRequestComment" -> {
                String id = threads.append(
                        variables.path("subjectId").asString(),
                        COMMENT_ID,
                        variables.path("body").asString());
                yield data(Map.of("addComment", Map.of("commentEdge", Map.of("node", Map.of("id", id)))));
            }
            case "GetFeedbackReviews" ->
                data(Map.of(
                        "repository",
                        Map.of(
                                "pullRequest",
                                Map.of(
                                        "reviews",
                                        Map.of(
                                                "nodes",
                                                reviews.values().stream()
                                                        .filter(review -> review.parent()
                                                                .equals(pullRequest(
                                                                        path(variables), number(variables))))
                                                        .map(PendingReview::fields)
                                                        .toList(),
                                                "pageInfo",
                                                Map.of("hasNextPage", false))))));
            case "GetFeedbackPullRequestHead" -> {
                String head = heads.get(pullRequest(path(variables), number(variables)));
                yield head == null
                        ? Map.of("errors", List.of(Map.of("message", "GitHub did not answer")))
                        : data(Map.of("repository", Map.of("pullRequest", Map.of("headRefOid", head))));
            }
            case "GetPullRequestReviewThreads" ->
                data(Map.of(
                        "repository",
                        Map.of(
                                "pullRequest",
                                Map.of(
                                        "reviewThreads",
                                        Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false))))));
            case "GetOwnedFeedbackCopies" -> {
                var nodes = json.createArrayNode();
                for (var id : variables.path("ids")) {
                    var review = reviews.get(id.asString());
                    if (review == null) {
                        nodes.addNull();
                        continue;
                    }
                    ObjectNode copy = json.valueToTree(review.fields());
                    copy.put("__typename", "PullRequestReview");
                    copy.put("bodyHTML", "<p>" + review.body() + "</p>");
                    copy.putNull("editor");
                    copy.putObject("pullRequest").put("id", review.parent());
                    nodes.add(copy);
                }
                yield data(Map.of("viewer", Map.of("login", "hephaestus-test-bot"), "nodes", nodes));
            }
            case "AddPullRequestReviewWithThreads" -> {
                var review = new PendingReview(
                        variables.path("pullRequestId").asString(),
                        "PRR_" + UUID.randomUUID(),
                        variables.path("body").asString(),
                        variables.path("commitOID").asString(),
                        new AtomicBoolean());
                reviews.put(review.id(), review);
                yield data(Map.of("addPullRequestReview", Map.of("pullRequestReview", review.fields())));
            }
            case "SubmitFeedbackReview" -> {
                var review = reviews.get(variables.path("reviewId").asString());
                if (review == null) yield Map.of("errors", List.of(Map.of("message", "Unknown review")));
                if (review.submitted().compareAndSet(false, true))
                    threads.publish(review.parent(), review.id(), review.body());
                yield data(Map.of("submitPullRequestReview", Map.of("pullRequestReview", review.fields())));
            }
            case "UpdateFeedbackReview" -> {
                var review = reviews.computeIfPresent(
                        variables.path("id").asString(),
                        (id, posted) -> posted.withBody(variables.path("body").asString()));
                if (review == null) yield Map.of("errors", List.of(Map.of("message", "Could not resolve to a node")));
                if (review.submitted().get()) threads.edit(review.parent(), review.id(), review.body());
                yield data(Map.of("updatePullRequestReview", Map.of("pullRequestReview", review.fields())));
            }
            default -> Map.of("errors", List.of(Map.of("message", "Unscripted GitHub document " + operation)));
        };
    }

    private Object project(String path) {
        Project project = projects.get(path);
        if (project == null) return Map.of("errors", List.of(Map.of("message", "Unscripted GitHub repository")));
        String url = "https://github.com/" + path;
        var issue = Map.of(
                "__typename",
                "Issue",
                "id",
                "I_" + project.id(),
                "fullDatabaseId",
                Long.toString(project.id() + 1),
                "number",
                1,
                "title",
                project.issueTitle(),
                "state",
                "OPEN",
                "url",
                url + "/issues/1",
                "createdAt",
                "2026-01-01T00:00:00Z",
                "updatedAt",
                "2026-01-01T00:00:00Z");
        return data(Map.of(
                "repository",
                Map.of(
                        "id",
                        "R_" + project.id(),
                        "databaseId",
                        project.id(),
                        "name",
                        path.substring(path.indexOf('/') + 1),
                        "nameWithOwner",
                        path,
                        "url",
                        url,
                        "visibility",
                        "PRIVATE",
                        "isPrivate",
                        true,
                        "isArchived",
                        false,
                        "isDisabled",
                        false,
                        "issues",
                        Map.of("totalCount", 1, "nodes", List.of(issue), "pageInfo", Map.of("hasNextPage", false)))));
    }

    private Object restorePage(JsonNode variables) {
        String path = path(variables);
        Long repositoryId = restoreRepositories.get(path);
        if (repositoryId == null) return Map.of("errors", List.of(Map.of("message", "Unscripted GitHub restore read")));
        var comments = threads.on(pullRequest(path, number(variables))).stream()
                .map(note -> Map.of("id", note.id(), "body", note.body(), "viewerDidAuthor", true))
                .toList();
        var pageInfo = Map.of("hasNextPage", false);
        var empty = Map.of("nodes", List.of(), "pageInfo", pageInfo);
        var target = Map.of(
                "__typename",
                "PullRequest",
                "comments",
                Map.of("nodes", comments, "pageInfo", pageInfo),
                "reviews",
                empty,
                "reviewThreads",
                empty);
        return data(Map.of("repository", Map.of("databaseId", repositoryId, "target", target)));
    }

    private static Map<String, Object> data(Map<String, Object> fields) {
        return Map.of("data", fields);
    }

    private static String path(JsonNode variables) {
        return variables.path("owner").asString() + "/" + variables.path("name").asString();
    }

    private static int number(JsonNode variables) {
        return variables.path("number").asInt();
    }

    private static Mono<String> body(ClientRequest request) {
        var written = new MockClientHttpRequest(request.method(), request.url());
        return request.body()
                .insert(written, new BodyInserter.Context() {
                    @Override
                    public List<HttpMessageWriter<?>> messageWriters() {
                        return ExchangeStrategies.withDefaults().messageWriters();
                    }

                    @Override
                    public Optional<ServerHttpRequest> serverRequest() {
                        return Optional.empty();
                    }

                    @Override
                    public Map<String, Object> hints() {
                        return Map.of();
                    }
                })
                .then(Mono.defer(written::getBodyAsString));
    }
}
