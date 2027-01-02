package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import graphql.language.NonNullType;
import graphql.language.OperationDefinition;
import graphql.parser.Parser;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * A GitLab with one connected group, the groups below it and their members. It answers the same until a test changes
 * them, except where a test gives a single answer to the next request of a kind.
 */
final class GitLabGroupAnswers {
    static final String URL = "https://gitlab.lrz.de";

    /** GitLab names a group that it does not show, or that is gone, with null. */
    static final String NO_GROUP = "{\"data\":{\"group\":null}}";

    /** An e-mail invitation nobody has accepted: GraphQL lists it with no user. */
    static final String PENDING_INVITATION = """
        {"user":null,"accessLevel":{"stringValue":"DEVELOPER","integerValue":30}}
        """;

    private record Listed(long nativeId, long parentNativeId) {}

    private final String rootPath;
    private long rootId;
    private String rootParent = "null";
    private final Map<String, Listed> below = new LinkedHashMap<>();

    /** The members by group path and relation. */
    private final Map<String, List<String>> members = new HashMap<>();

    /** Single answers by request, each used once and in order. */
    private final Map<String, Deque<String>> once = new HashMap<>();

    /** A change made while GitLab answers that request, once. */
    private final Map<String, Runnable> whileAnswering = new HashMap<>();

    /** The {@code relations} that each request asked for. */
    final Map<String, Object> relationsAsked = new HashMap<>();

    private String request = "";

    GitLabGroupAnswers(long rootId, String rootPath) {
        this.rootId = rootId;
        this.rootPath = rootPath;
    }

    /** Another group has the path of the connected one now. */
    void anotherRoot(long nativeId) {
        rootId = nativeId;
    }

    void rootParent(@Nullable Long nativeId) {
        rootParent = nativeId == null ? "null" : "{\"id\":\"gid://gitlab/Group/%d\"}".formatted(nativeId);
    }

    void list(long nativeId, String path, long parentNativeId) {
        below.put(path, new Listed(nativeId, parentNativeId));
    }

    void unlist(String path) {
        below.remove(path);
    }

    /** The group's own members. */
    void members(String path, String... listed) {
        membersBy("DIRECT", path, listed);
    }

    void membersBy(String relation, String path, String... listed) {
        members.put(path + " " + relation, List.of(listed));
    }

    void once(String request, String... pages) {
        once.computeIfAbsent(request, key -> new ArrayDeque<>()).addAll(List.of(pages));
    }

    void whileAnswering(String request, Runnable change) {
        whileAnswering.put(request, change);
    }

    static String ownMembers(String path) {
        return "GetGroupMembers " + path + " DIRECT";
    }

    static String member(long nativeId, String username, int accessLevel) {
        return """
            {"user":{"id":"gid://gitlab/User/%d","username":"%s","name":"%s","avatarUrl":null,
             "webUrl":"%s/%s","publicEmail":null},
             "accessLevel":{"stringValue":"%s","integerValue":%d}}
            """.formatted(
                        nativeId,
                        username,
                        username,
                        URL,
                        username,
                        accessLevel >= 40 ? "MAINTAINER" : accessLevel >= 30 ? "DEVELOPER" : "GUEST",
                        accessLevel);
    }

    static String groupPage(long groupId, boolean hasNextPage, String... listed) {
        return """
            {"data":{"group":{"id":"gid://gitlab/Group/%d",
             "groupMembers":{"pageInfo":{"hasNextPage":%s,"endCursor":%s},"nodes":[%s]}}}}
            """.formatted(groupId, hasNextPage, hasNextPage ? "\"next\"" : "null", String.join(",", listed));
    }

    static String projectPage(long projectId, boolean hasNextPage, String... listed) {
        String own = String.join(",", listed).replace("{\"user\":", "{\"__typename\":\"ProjectMember\",\"user\":");
        return """
            {"data":{"project":{"id":"gid://gitlab/Project/%d","projectMembers":{"pageInfo":{"hasNextPage":%s,
             "endCursor":%s},"nodes":[%s]}}}}
            """.formatted(projectId, hasNextPage, hasNextPage ? "\"next\"" : "null", own);
    }

    /** A page of a group's members with the project below it that the request names. */
    static String above(long projectId, String page) {
        return page.replace(
                "{\"data\":{", "{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/" + projectId + "\"},");
    }

    HttpGraphQlClient client() {
        WebClient.Builder webClient = WebClient.builder().exchangeFunction(sent -> {
            Optional.ofNullable(whileAnswering.remove(request)).ifPresent(Runnable::run);
            String answer = answer();
            assertThat(answer)
                    .as("GitLab was asked more than the test answers: %s", request)
                    .isNotNull();
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(Objects.requireNonNull(answer))
                    .build());
        });
        return HttpGraphQlClient.builder(webClient)
                .url(URL + "/api/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/gitlab/operations/"),
                                new ClassPathResource("graphql/gitlab/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"))))
                .interceptor(new GraphQlClientInterceptor() {
                    @Override
                    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest asked, Chain chain) {
                        note(asked);
                        return chain.next(asked);
                    }
                })
                .build();
    }

    private void note(ClientGraphQlRequest asked) {
        var operation = Parser.parse(asked.getDocument())
                .getDefinitionsOfType(OperationDefinition.class)
                .getFirst();
        request = operation.getName() + " " + asked.getVariables().get("fullPath");
        for (var variable : operation.getVariableDefinitions()) {
            if (variable.getType() instanceof NonNullType) {
                assertThat(asked.getVariables().get(variable.getName()))
                        .as("%s requires $%s", request, variable.getName())
                        .isNotNull();
            }
        }
        Object relations = asked.getVariables().get("relations");
        if (relations == null) return;
        // The sync of the groups asks for one relation at a time.
        if (request.startsWith("GetGroupMembers ") && relations instanceof List<?> list && list.size() == 1) {
            request += " " + list.getFirst();
        }
        relationsAsked.put(request, relations);
    }

    private @Nullable String answer() {
        String single = Optional.ofNullable(once.get(request)).map(Deque::poll).orElse(null);
        if (single != null) return single;
        if (request.equals("GetGroupDescendants " + rootPath)) return tree();
        String[] words = request.split(" ", -1);
        if (!"GetGroupMembers".equals(words[0]) || words.length != 3) return null;
        Long groupId = words[1].equals(rootPath)
                ? (Long) rootId
                : Optional.ofNullable(below.get(words[1])).map(Listed::nativeId).orElse(null);
        if (groupId == null) return NO_GROUP;
        return groupPage(
                groupId,
                false,
                members.getOrDefault(words[1] + " " + words[2], List.of()).toArray(String[]::new));
    }

    private String tree() {
        var nodes = below.entrySet().stream()
                .map(group -> "{%s,\"parent\":{\"id\":\"gid://gitlab/Group/%d\"}}"
                        .formatted(
                                fields(group.getValue().nativeId(), group.getKey()),
                                group.getValue().parentNativeId()))
                .toList();
        return """
            {"data":{"group":{%s,"parent":%s,"descendantGroups":{"pageInfo":{"hasNextPage":false,"endCursor":null},
             "nodes":[%s]}}}}
            """.formatted(fields(rootId, rootPath), rootParent, String.join(",", nodes));
    }

    private static String fields(long id, String path) {
        return """
            "id":"gid://gitlab/Group/%d","fullPath":"%s","name":"%s","avatarUrl":null,"webUrl":"%s/%s",
            "description":null,"visibility":"private"
            """.formatted(id, path, path.substring(path.lastIndexOf('/') + 1), URL, path)
                .strip();
    }
}
