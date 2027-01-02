package de.tum.cit.aet.hephaestus.context.integrations.gitlab.actions.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient.Request;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/**
 * One GitLab: GraphQL reads, REST discussion threads that both of them see, and the bot's account. A discussion's first note is resolvable, and only a PUT of its discussion changes it.
 */
public final class ScriptedGitLabNotes {

    /** The server that {@link ScriptedGitLabTransport} routes to this GitLab. */
    public static final String SERVER = "https://gitlab.scripted.test";

    private static final String BOT = "gid://gitlab/User/1";
    private static final Pattern DISCUSSIONS = Pattern.compile(".*/merge_requests/(\\d+)/discussions(?:/(d\\d+))?");
    private static final Pattern NOTES = Pattern.compile(".*/merge_requests/(\\d+)/notes");

    private final ScriptedCommentThreads threads = new ScriptedCommentThreads("gid://gitlab/Note/");

    private record MergeRequest(String project, int iid) {}

    private final Map<MergeRequest, Map<String, Object>> readiness = new ConcurrentHashMap<>();

    public void readiness(
            String project,
            int iid,
            long projectId,
            long mergeRequestId,
            Instant updatedAt,
            String head,
            String targetBranch,
            @Nullable String base) {
        Map<String, Object> mergeRequest = new HashMap<>();
        mergeRequest.put("id", "gid://gitlab/MergeRequest/" + mergeRequestId);
        mergeRequest.put("state", "opened");
        mergeRequest.put("updatedAt", updatedAt.toString());
        mergeRequest.put("diffHeadSha", head);
        mergeRequest.put("targetBranch", targetBranch);
        if (base != null) mergeRequest.put("diffRefs", Map.of("headSha", head, "baseSha", base));
        readiness.put(
                new MergeRequest(project, iid),
                Map.of("project", Map.of("id", "gid://gitlab/Project/" + projectId, "mergeRequest", mergeRequest)));
    }

    private final Map<String, Map<String, Object>> positions = new ConcurrentHashMap<>();
    private final Set<String> resolved = ConcurrentHashMap.newKeySet();
    private final GitLabCalls.Access graphQl = mock(GitLabCalls.Access.class);
    private final HttpGraphQlClient client = ScriptedGraphQlClient.of(this::answer);
    private final ScriptedGitLabRest rest = new ScriptedGitLabRest(this::discuss);

    public ScriptedGitLabNotes() {
        // The scripted client sends no request, so it asks no write guard.
        when(graphQl.graphQl(any())).thenReturn(client);
        when(graphQl.graphQl(any(), any())).thenReturn(client);
    }

    /** Stubbed with the scripted GraphQL client. */
    GitLabCalls.Access graphQl() {
        return graphQl;
    }

    /** A person's note that opens a discussion of a merge request, as a review command does. */
    public void personNote(String discussion, long noteId, String body) {
        threads.publish(discussion, "gid://gitlab/DiscussionNote/" + noteId, body);
    }

    public ScriptedCommentThreads threads() {
        return threads;
    }

    Mono<ClientResponse> exchange(ClientRequest request) {
        return rest.exchange(request);
    }

    public static String mergeRequest(int iid) {
        return "gid://gitlab/MergeRequest/" + iid;
    }

    private static long number(String globalId) {
        return Long.parseLong(globalId.substring(globalId.lastIndexOf('/') + 1));
    }

    // GitLab's REST discussions API: a diff thread with the asked position, or an overview thread without one.
    @SuppressWarnings("unchecked")
    private Mono<ClientResponse> discuss(ScriptedGitLabRest.Call call) {
        var listed = NOTES.matcher(call.path());
        if (listed.matches() && HttpMethod.GET.equals(call.method()))
            return ScriptedGitLabRest.respond(
                    200,
                    threads.on(mergeRequest(Integer.parseInt(listed.group(1)))).stream()
                            .map(note -> note(note.id(), note.body()))
                            .toList());
        if (call.path().endsWith("/api/v4/user"))
            return ScriptedGitLabRest.respond(200, Map.of("id", number(BOT), "username", "hephaestus-bot"));
        var item = Pattern.compile(".*/merge_requests/([0-9]+)(?:/notes/([0-9]+))?")
                .matcher(call.path());
        if (item.matches()) {
            int iid = Integer.parseInt(item.group(1));
            if (item.group(2) == null && HttpMethod.GET.equals(call.method()))
                return ScriptedGitLabRest.respond(200, Map.of("iid", iid));
            String parent = mergeRequest(iid);
            for (var comment : threads.on(parent)) {
                if (!String.valueOf(number(comment.id())).equals(item.group(2))) continue;
                if (HttpMethod.GET.equals(call.method()))
                    return ScriptedGitLabRest.respond(200, note(comment.id(), comment.body()));
                if (HttpMethod.PUT.equals(call.method())) {
                    String body = String.valueOf(call.json().get("body"));
                    threads.edit(parent, comment.id(), body);
                    return ScriptedGitLabRest.respond(200, note(comment.id(), body));
                }
                if (HttpMethod.DELETE.equals(call.method())) {
                    threads.delete(parent, comment.id());
                    return ScriptedGitLabRest.respond(204, Map.of());
                }
            }
            return ScriptedGitLabRest.respond(404, Map.of("message", "404 Not found"));
        }
        var path = DISCUSSIONS.matcher(call.path());
        if (!path.matches()) return Mono.error(new IllegalStateException("Unscripted GitLab REST call " + call.path()));
        String thread = mergeRequest(Integer.parseInt(path.group(1)));
        if (HttpMethod.GET.equals(call.method())) {
            for (var note : threads.on(thread))
                if (("d" + number(note.id())).equals(path.group(2)))
                    return ScriptedGitLabRest.respond(200, discussion(note.id(), note.body()));
            return ScriptedGitLabRest.respond(404, Map.of("message", "404 Not found"));
        }
        Map<String, Object> request = call.json();
        if (HttpMethod.PUT.equals(call.method())) {
            for (var note : threads.on(thread))
                if (("d" + number(note.id())).equals(path.group(2))) {
                    boolean resolve = Boolean.TRUE.equals(request.get("resolved"));
                    if (resolve) resolved.add(note.id());
                    else resolved.remove(note.id());
                    return ScriptedGitLabRest.respond(200, discussion(note.id(), note.body()));
                }
            return ScriptedGitLabRest.respond(404, Map.of("message", "404 Not found"));
        }
        Object position = request.get("position");
        String body = Objects.requireNonNull((String) request.get("body"));
        String id = threads.append(
                thread, position == null ? "gid://gitlab/DiscussionNote/" : "gid://gitlab/DiffNote/", body);
        if (position != null) positions.put(id, (Map<String, Object>) position);
        return ScriptedGitLabRest.respond(201, discussion(id, body));
    }

    private Map<String, Object> note(String id, String body) {
        Map<String, Object> note = new LinkedHashMap<>();
        note.put("id", number(id));
        note.put("type", id.contains("/DiffNote/") ? "DiffNote" : "DiscussionNote");
        note.put("body", body);
        note.put("system", false);
        note.put("author", Map.of("id", number(BOT)));
        note.put("position", positions.get(id));
        note.put("resolvable", true);
        note.put("resolved", resolved.contains(id));
        note.put("resolved_by", resolved.contains(id) ? Map.of("id", number(BOT)) : null);
        return note;
    }

    private Map<String, Object> discussion(String id, String body) {
        return Map.of("id", "d" + number(id), "individual_note", false, "notes", List.of(note(id, body)));
    }

    private Mono<ClientGraphQlResponse> answer(Request request) {
        return switch (request.document()) {
            case "GetMergeRequestReadiness" ->
                Mono.just(GraphQlResponses.of(
                        readiness.getOrDefault(new MergeRequest(request.text("fullPath"), iid(request)), Map.of()),
                        List.of()));
            case "GetMergeRequestDiscussions" ->
                threads.read(
                        mergeRequest(iid(request)),
                        notes -> Map.of(
                                "currentUser.id",
                                BOT,
                                "project.mergeRequest.discussions",
                                Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", discussions(notes))));
            default -> Mono.error(new IllegalStateException("Unscripted GitLab document " + request.document()));
        };
    }

    private List<Map<String, Object>> discussions(List<ScriptedCommentThreads.Comment> notes) {
        var groups = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (var note : notes) {
            Map<String, Object> node = new HashMap<>();
            node.put("id", note.id());
            node.put("body", note.body());
            node.put("internal", false);
            node.put("system", false);
            node.put("author", Map.of("id", BOT));
            node.put("position", projected(positions.get(note.id())));
            groups.computeIfAbsent("d" + number(note.id()), ignored -> new ArrayList<>())
                    .add(node);
        }
        var discussions = new ArrayList<Map<String, Object>>();
        groups.forEach((id, nodes) -> discussions.add(Map.of(
                "id",
                "gid://gitlab/Discussion/" + id,
                "notes",
                Map.of("nodes", nodes, "pageInfo", Map.of("hasNextPage", false)))));
        return discussions;
    }

    // GraphQL's DiffPosition carries the position's own line, not its range.
    private static @Nullable Map<String, Object> projected(@Nullable Map<String, Object> rest) {
        if (rest == null) return null;
        Map<String, Object> position = new HashMap<>();
        position.put("oldPath", rest.get("old_path"));
        position.put("newPath", rest.get("new_path"));
        position.put("oldLine", rest.get("old_line"));
        position.put("newLine", rest.get("new_line"));
        position.put(
                "diffRefs",
                Map.of(
                        "baseSha",
                        rest.get("base_sha"),
                        "headSha",
                        rest.get("head_sha"),
                        "startSha",
                        rest.get("start_sha")));
        return position;
    }

    private static int iid(Request request) {
        return Integer.parseInt(request.text("iid"));
    }
}
