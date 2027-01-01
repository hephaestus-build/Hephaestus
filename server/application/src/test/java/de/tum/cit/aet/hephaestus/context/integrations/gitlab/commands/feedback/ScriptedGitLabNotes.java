package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient.Request;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/**
 * One GitLab: GraphQL reads and summaries, REST discussion threads that both of them see, the bot's account, and the
 * merge request's diff versions. A discussion's first note is resolvable, and only a PUT of its discussion changes it.
 */
public final class ScriptedGitLabNotes {

    /** The server that {@link ScriptedGitLabTransport} routes to this GitLab. */
    public static final String SERVER = "https://gitlab.scripted.test";

    private static final String BOT = "gid://gitlab/User/1";
    private static final String PERSON = "gid://gitlab/User/2";
    private static final Pattern DISCUSSIONS = Pattern.compile(".*/merge_requests/(\\d+)/discussions(?:/(d\\d+))?");
    private static final Pattern VERSIONS = Pattern.compile(".*/merge_requests/(\\d+)/versions(?:/(\\d+))?");

    private final ScriptedCommentThreads threads = new ScriptedCommentThreads("gid://gitlab/Note/");
    private final Map<String, Set<String>> commandDiscussions = new ConcurrentHashMap<>();
    private final Set<String> personNotes = ConcurrentHashMap.newKeySet();
    private final SummaryCommentWriter channel;
    private boolean rejectPositions;
    private final List<Map<String, Object>> drafts = new ArrayList<>();
    // GitLab CE 19.5 answers a draft created without a position with this position, not with null.
    private static final Map<String, Object> UNPOSITIONED = unpositioned();
    private final Map<String, String> replies = new ConcurrentHashMap<>();
    private final Set<String> internal = ConcurrentHashMap.newKeySet();
    private final Set<String> missingVisibility = ConcurrentHashMap.newKeySet();

    private int draftCalls;
    private int failDraft;

    private record MergeRequest(String project, int iid) {}

    private final Map<MergeRequest, Map<String, Object>> readiness = new ConcurrentHashMap<>();
    private final Map<MergeRequest, Long> restoreProjects = new ConcurrentHashMap<>();
    private final Map<Integer, String> heads = new ConcurrentHashMap<>();
    private final Map<Integer, Long> requestIds = new ConcurrentHashMap<>();
    private final Set<Integer> unnamedRequests = ConcurrentHashMap.newKeySet();
    private final Set<Integer> merged = ConcurrentHashMap.newKeySet();
    private final Set<Integer> deletedBranches = ConcurrentHashMap.newKeySet();
    private final Set<Integer> unreadableRepositories = ConcurrentHashMap.newKeySet();
    private final Set<Integer> mergeOnBranchRead = ConcurrentHashMap.newKeySet();
    private final Map<Integer, String> branches = new ConcurrentHashMap<>();
    private boolean failDelete;
    private int loseDraftAnswer;
    private int unansweredDraft;
    private int unansweredStatus;
    private boolean publishOnDraftRead;
    private boolean losePublish;
    private boolean limitPublish;
    private int bulkPublications;
    private @Nullable String limited;

    /**
     * Sets a merge request's head on GitLab, as a push does, whether or not a webhook tells this server. A merge
     * request with no head set answers its head read with an error, as an unreachable provider does.
     */
    void head(int iid, @Nullable String sha) {
        branches.remove(iid);
        if (sha == null) heads.remove(iid);
        else heads.put(iid, sha);
    }

    /**
     * Gives the merge request at this number its global ID, as the mirror row's native ID. A new request that takes a
     * deleted one's number has another ID. Unset, the ID is the number.
     */
    public void mergeRequestId(int iid, long id) {
        requestIds.put(iid, id);
    }

    /** GitLab answers the merge request at this number without its global ID, until it is named again. */
    public void withholdMergeRequestId(int iid, boolean withheld) {
        if (withheld) unnamedRequests.add(iid);
        else unnamedRequests.remove(iid);
    }

    public void readiness(
            String project,
            int iid,
            long projectId,
            long mergeRequestId,
            Instant updatedAt,
            String head,
            String targetBranch,
            @Nullable String base) {
        mergeRequestId(iid, mergeRequestId);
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

    /** Moves only the source branch, as a push does before GitLab refreshes the merge request's diff. */
    void branchHead(int iid, String sha) {
        branches.put(iid, sha);
    }

    void merge(int iid) {
        merged.add(iid);
    }

    void deleteBranch(int iid) {
        deletedBranches.add(iid);
    }

    void hideSourceRepository(int iid) {
        unreadableRepositories.add(iid);
    }

    void mergeAndDeleteOnBranchRead(int iid) {
        mergeOnBranchRead.add(iid);
    }

    void failDraft(int call) {
        failDraft = call;
    }

    /** The draft creation of this call is saved, but a proxy answers it with this status. */
    void proxyAnswersDraft(int call, int status) {
        unansweredDraft = call;
        unansweredStatus = status;
    }

    /** The draft creation of this call is saved, but its answer is lost. */
    void loseDraftAnswer(int call) {
        loseDraftAnswer = call;
    }

    void failDelete(boolean fail) {
        failDelete = fail;
    }

    /** The next read of the drafts finds them already published, as a publication that lands concurrently does. */
    void publishOnNextDraftRead() {
        publishOnDraftRead = true;
    }

    void losePublish(boolean lose) {
        losePublish = lose;
    }

    /** GitLab limits the bulk publication alone, and names no time. */
    void limitPublish(boolean limit) {
        limitPublish = limit;
    }

    /** The next reads at this address below the merge request are limited, and GitLab names no time. */
    void limit(String address) {
        limited = address;
    }

    int bulkPublications() {
        return bulkPublications;
    }

    int pendingDrafts() {
        return drafts.size();
    }

    /** A draft that a person wrote with the token's account. */
    void personDraft(String body) {
        var draft = new LinkedHashMap<String, Object>();
        draft.put("id", 10_000L + drafts.size());
        draft.put("author_id", 1L);
        draft.put("note", body);
        draft.put("discussion_id", null);
        draft.put("position", null);
        drafts.add(draft);
    }

    void foreignDraft() {
        var draft = new LinkedHashMap<String, Object>();
        draft.put("id", 999L);
        draft.put("author_id", 1L);
        draft.put("note", "An unrelated draft");
        draft.put("discussion_id", null);
        draft.put("position", null);
        drafts.add(draft);
    }

    private final Map<String, Map<String, Object>> positions = new ConcurrentHashMap<>();
    private final Set<String> resolved = ConcurrentHashMap.newKeySet();
    // One fake serves every test of a cached context, so what a test reads back is kept per merge request.
    private final Map<Integer, List<String>> threadWrites = new ConcurrentHashMap<>();
    private final Map<Integer, List<Map<String, Object>>> versions = new ConcurrentHashMap<>();
    private final AtomicInteger versionIds = new AtomicInteger();
    private final GitLabCalls.Access graphQl = mock(GitLabCalls.Access.class);
    private final HttpGraphQlClient client = ScriptedGraphQlClient.of(this::answer);
    private final ScriptedGitLabRest rest = new ScriptedGitLabRest(this::discuss);

    public ScriptedGitLabNotes(OutboundEgressGuard egressGuard) {
        this(egressGuard, ScmFeedbackFixtures.resolver());
    }

    ScriptedGitLabNotes(OutboundEgressGuard egressGuard, ScmCommentTargetResolver targets) {
        // The scripted client sends no request, so it asks no write guard.
        when(graphQl.graphQl(any())).thenReturn(client);
        when(graphQl.graphQl(any(), any())).thenReturn(client);
        channel = summaryWriter(graphQl, egressGuard, targets, rest);
    }

    /** A summary writer for a test outside this package, whose provider refuses no edit: it makes no REST call. */
    public static GitLabSummaryWriter summaryWriter(
            GitLabCalls gitlab, OutboundEgressGuard egressGuard, ScmCommentTargetResolver targets) {
        return new GitLabSummaryWriter(
                new GitLabNotesApi(egressGuard), gitlab, egressGuard, targets, ScmFeedbackFixtures.formatter());
    }

    private static GitLabSummaryWriter summaryWriter(
            GitLabCalls.Access graphQl,
            OutboundEgressGuard egressGuard,
            ScmCommentTargetResolver targets,
            ScriptedGitLabRest rest) {
        return new GitLabSummaryWriter(
                new GitLabNotesApi(egressGuard),
                GitLabCallsFixture.withGraphQlOf(
                        graphQl,
                        GitLabCallsFixture.answeredBy(
                                GitLabCallsFixture.connectedEverywhere("https://gitlab.example.test", "fixture-token"),
                                rest)),
                egressGuard,
                targets,
                ScmFeedbackFixtures.formatter());
    }

    void rejectPositions(boolean reject) {
        rejectPositions = reject;
    }

    /** Stubbed with the scripted GraphQL client. */
    GitLabCalls.Access graphQl() {
        return graphQl;
    }

    public void restoreProject(String project, int iid, long projectId) {
        restoreProjects.put(new MergeRequest(project, iid), projectId);
    }

    private Mono<ClientGraphQlResponse> markerPage(Request request) {
        int number = iid(request);
        Long projectId = restoreProjects.get(new MergeRequest(request.text("project"), number));
        if (projectId == null) return Mono.error(new IllegalArgumentException("Unscripted GitLab restore read"));
        var nodes = threads.on(mergeRequest(number)).stream()
                .map(note -> {
                    var node = new HashMap<String, @Nullable Object>();
                    node.put("id", note.id());
                    node.put("body", note.body());
                    node.put("author", Map.of("id", BOT));
                    node.put("discussion", Map.of("id", "gid://gitlab/Discussion/" + discussionOf(note.id())));
                    node.put("position", projected(positions.get(note.id())));
                    return node;
                })
                .toList();
        var notes = Map.of("nodes", nodes, "pageInfo", Map.of("hasPreviousPage", false));
        var project = Map.of("id", "gid://gitlab/Project/" + projectId, "target", Map.of("notes", notes));
        return Mono.just(GraphQlResponses.of(Map.of("currentUser", Map.of("id", BOT), "project", project), List.of()));
    }

    List<ScriptedGitLabRest.Call> calls() {
        return rest.calls();
    }

    List<ScriptedGitLabRest.Call> posts() {
        return rest.calls().stream()
                .filter(call -> HttpMethod.POST.equals(call.method()))
                .toList();
    }

    public SummaryCommentWriter channel() {
        return channel;
    }

    /** A person's note that opens a discussion of a merge request, as a review command does. */
    public void personNote(String mergeRequest, String discussion, long noteId, String body) {
        String id = "gid://gitlab/DiscussionNote/" + noteId;
        personNotes.add(id);
        commandDiscussions
                .computeIfAbsent(mergeRequest, ignored -> ConcurrentHashMap.newKeySet())
                .add(discussion);
        threads.publish(discussion, id, body);
    }

    public ScriptedCommentThreads threads() {
        return threads;
    }

    /** Whether the discussion that {@code noteId} starts is resolved. */
    public boolean resolved(String noteId) {
        return resolved.contains(noteId);
    }

    /** Every thread state written on merge request {@code iid}, as {@code <discussion> resolved=<state>}, in order. */
    public List<String> threadWrites(int iid) {
        return List.copyOf(threadWrites.getOrDefault(iid, List.of()));
    }

    /** Adds a diff version of merge request {@code iid}: its commits and the GitLab diff of each file. */
    public void diffVersion(int iid, String base, String start, String head, String path, String diff) {
        var version = new LinkedHashMap<String, Object>();
        version.put("id", versionIds.incrementAndGet());
        version.put("state", "collected");
        version.put("base_commit_sha", base);
        version.put("head_commit_sha", head);
        version.put("start_commit_sha", start);
        version.put("diffs", List.of(Map.of("old_path", path, "new_path", path, "renamed_file", false, "diff", diff)));
        versions.computeIfAbsent(iid, ignored -> new CopyOnWriteArrayList<>()).add(version);
        // A push makes a new diff version, and the merge request's head is the head of its newest version.
        heads.put(iid, head);
        branches.remove(iid);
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
        if (limited != null
                && HttpMethod.GET.equals(call.method())
                && call.path().endsWith(limited))
            return ScriptedGitLabRest.respond(429, Map.of("message", "Retry later"));
        var pending = Pattern.compile(".*/merge_requests/(\\d+)/(draft_notes(?:/bulk_publish|/\\d+)?|notes)")
                .matcher(call.path());
        if (pending.matches()) return drafts(call, Integer.parseInt(pending.group(1)), pending.group(2));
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
        var version = VERSIONS.matcher(call.path());
        if (version.matches()) {
            var listed = versions.getOrDefault(Integer.parseInt(version.group(1)), List.of());
            if (version.group(2) == null) return ScriptedGitLabRest.respond(200, listed);
            for (var detail : listed)
                if (String.valueOf(detail.get("id")).equals(version.group(2)))
                    return ScriptedGitLabRest.respond(200, detail);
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
                    threadWrites
                            .computeIfAbsent(Integer.parseInt(path.group(1)), ignored -> new CopyOnWriteArrayList<>())
                            .add(path.group(2) + " resolved=" + resolve);
                    return ScriptedGitLabRest.respond(200, discussion(note.id(), note.body()));
                }
            return ScriptedGitLabRest.respond(404, Map.of("message", "404 Not found"));
        }
        Object position = request.get("position");
        if (position != null && rejectPositions)
            return ScriptedGitLabRest.respond(
                    400, Map.of("message", "400 Bad request - Note {:position=>[\"is invalid\"]}"));
        String body = Objects.requireNonNull((String) request.get("body"));
        String id = threads.append(
                thread, position == null ? "gid://gitlab/DiscussionNote/" : "gid://gitlab/DiffNote/", body);
        if (position != null) positions.put(id, (Map<String, Object>) position);
        return ScriptedGitLabRest.respond(201, discussion(id, body));
    }

    @SuppressWarnings("unchecked") // The fake stores the draft payloads submitted by this client.
    private Mono<ClientResponse> drafts(ScriptedGitLabRest.Call call, int iid, String endpoint) {
        String parent = mergeRequest(iid);
        if (HttpMethod.GET.equals(call.method())) {
            if (endpoint.equals("draft_notes") && publishOnDraftRead) {
                publishOnDraftRead = false;
                publish(parent);
            }
            if (endpoint.equals("draft_notes")) return ScriptedGitLabRest.respond(200, drafts);
            return ScriptedGitLabRest.respond(
                    200,
                    threads.on(parent).stream()
                            .map(note -> {
                                var row = new LinkedHashMap<String, Object>();
                                row.put("id", number(note.id()));
                                row.put("body", note.body());
                                row.put("author", Map.of("id", 1));
                                row.put("system", false);
                                row.put("internal", internal.contains(note.id()));
                                return row;
                            })
                            .toList());
        }
        if (HttpMethod.DELETE.equals(call.method())) {
            if (failDelete) return ScriptedGitLabRest.respond(503, Map.of("message", "Draft deletion failed"));
            long id = Long.parseLong(endpoint.substring("draft_notes/".length()));
            return drafts.removeIf(draft -> ((Number) Objects.requireNonNull(draft.get("id"))).longValue() == id)
                    ? ScriptedGitLabRest.respond(204, "")
                    : ScriptedGitLabRest.respond(404, Map.of("message", "404 Not found"));
        }
        var fields = call.json();
        if (endpoint.equals("draft_notes")) {
            draftCalls++;
            if (draftCalls == failDraft)
                return ScriptedGitLabRest.respond(429, Map.of("message", "Draft creation refused"));
            if (rejectPositions && fields.get("position") != null)
                return ScriptedGitLabRest.respond(400, Map.of("message", Map.of("position", List.of("is invalid"))));
            var draft = new LinkedHashMap<String, Object>();
            draft.put("id", (long) draftCalls);
            draft.put("author_id", 1);
            draft.put("note", fields.get("note"));
            draft.put("discussion_id", fields.get("in_reply_to_discussion_id"));
            draft.put("position", fields.get("position") == null ? UNPOSITIONED : fields.get("position"));
            drafts.add(draft);
            if (draftCalls == unansweredDraft)
                return ScriptedGitLabRest.respond(unansweredStatus, Map.of("message", "Timeout"));
            if (draftCalls == loseDraftAnswer)
                return Mono.error(new IllegalStateException("Response lost after the draft was saved"));
            return ScriptedGitLabRest.respond(201, draft);
        }
        if (!endpoint.equals("draft_notes/bulk_publish")) return Mono.error(new IllegalArgumentException(endpoint));
        if (limitPublish) return ScriptedGitLabRest.respond(429, Map.of("message", "Retry later"));
        publish(parent);
        if (fields.get("note") instanceof String summary) {
            String id = threads.append(parent, "gid://gitlab/Note/", summary);
            if (Boolean.TRUE.equals(fields.get("internal"))) internal.add(id);
        }
        return losePublish
                ? Mono.error(new IllegalStateException("Response lost after bulk publication"))
                : ScriptedGitLabRest.respond(204, "");
    }

    @SuppressWarnings("unchecked") // The fake stores the draft payloads submitted by this client.
    private void publish(String parent) {
        bulkPublications++;
        for (var draft : drafts) {
            Object position = Objects.equals(draft.get("position"), UNPOSITIONED) ? null : draft.get("position");
            String id = threads.append(
                    parent,
                    position == null ? "gid://gitlab/DiscussionNote/" : "gid://gitlab/DiffNote/",
                    Objects.requireNonNull((String) draft.get("note")));
            if (draft.get("discussion_id") instanceof String thread) replies.put(id, thread);
            if (position != null) positions.put(id, (Map<String, Object>) position);
        }
        drafts.clear();
    }

    private static Map<String, Object> unpositioned() {
        var position = new LinkedHashMap<String, Object>();
        for (String field : List.of("base_sha", "start_sha", "head_sha", "old_path", "new_path"))
            position.put(field, null);
        position.put("position_type", "text");
        for (String field : List.of("old_line", "new_line", "line_range")) position.put(field, null);
        return Collections.unmodifiableMap(position);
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
        // These two reads are inline documents, without a name to select them by.
        if (request.document().contains("query CommandReplies(")) return commandReplies(request.text("id"));
        if (request.document().contains("query WorkDeliveryMarkerPage(")) return markerPage(request);
        return switch (request.document()) {
            case "GetFeedbackMergeRequestHead" -> {
                int iid = iid(request);
                String head = heads.get(iid);
                if (head == null) yield Mono.error(new IllegalStateException("GitLab did not answer"));
                var fields = new HashMap<String, Object>();
                if (!unnamedRequests.contains(iid))
                    fields.put(
                            "project.mergeRequest.id",
                            "gid://gitlab/MergeRequest/" + requestIds.getOrDefault(iid, (long) iid));
                fields.putAll(Map.of(
                        "project.mergeRequest.diffHeadSha",
                        head,
                        "project.mergeRequest.state",
                        merged.contains(iid) ? "merged" : "opened",
                        "project.mergeRequest.sourceBranchExists",
                        !deletedBranches.contains(iid),
                        "project.mergeRequest.sourceBranch",
                        "source-" + iid,
                        "project.mergeRequest.sourceProject.fullPath",
                        "group/project"));
                yield threads.resolve(fields);
            }
            case "GetFeedbackBranchHead" -> {
                String ref = request.text("ref");
                // GitLab resolves a bare name to a tag as readily as to a branch; only the full ref names the branch.
                if (!ref.startsWith("refs/heads/source-"))
                    yield Mono.error(new IllegalStateException("A branch is read by its full ref"));
                int iid = Integer.parseInt(ref.substring("refs/heads/source-".length()));
                if (mergeOnBranchRead.remove(iid)) {
                    merge(iid);
                    deleteBranch(iid);
                }
                if (unreadableRepositories.contains(iid) || deletedBranches.contains(iid))
                    yield threads.resolve(Map.of());
                String head = branches.getOrDefault(iid, heads.get(iid));
                yield head == null
                        ? Mono.error(new IllegalStateException("GitLab did not answer"))
                        : threads.resolve(Map.of("project.repository.commit.sha", head));
            }
            case "GetMergeRequestReadiness" ->
                Mono.just(GraphQlResponses.of(
                        readiness.getOrDefault(new MergeRequest(request.text("fullPath"), iid(request)), Map.of()),
                        List.of()));
            case "GetMergeRequestGlobalId" ->
                threads.resolve(Map.of("project.mergeRequest.id", mergeRequest(iid(request))));
            case "GetMergeRequestDiscussions" ->
                threads.read(
                        mergeRequest(iid(request)),
                        notes -> Map.of(
                                "currentUser.id",
                                BOT,
                                "project.mergeRequest.discussions",
                                Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", discussions(notes))));
            case "CreateMergeRequestDiscussionReply" ->
                threads.write(
                        request.text("discussionId"),
                        request.text("body"),
                        id -> Map.of("createNote", Map.of("note", Map.of("id", id), "errors", List.of())));
            default -> Mono.error(new IllegalStateException("Unscripted GitLab document " + request.document()));
        };
    }

    private Mono<ClientGraphQlResponse> commandReplies(String mergeRequest) {
        var notes = new ArrayList<Map<String, Object>>();
        for (var discussion : commandDiscussions.getOrDefault(mergeRequest, Set.of()))
            for (var note : threads.on(discussion))
                notes.add(Map.of(
                        "id",
                        note.id(),
                        "body",
                        note.body(),
                        "discussion",
                        Map.of("id", discussion),
                        "author",
                        Map.of("id", personNotes.contains(note.id()) ? PERSON : BOT)));
        var page = Map.of("nodes", notes, "pageInfo", Map.of("hasNextPage", false));
        return Mono.just(GraphQlResponses.of(
                Map.of("currentUser", Map.of("id", BOT), "mergeRequest", Map.of("notes", page)), List.of()));
    }

    void internal(String noteId) {
        internal.add(noteId);
    }

    void omitVisibility(String noteId) {
        missingVisibility.add(noteId);
    }

    boolean isInternal(String noteId) {
        return internal.contains(noteId);
    }

    String discussionOf(String noteId) {
        return replies.getOrDefault(noteId, "d" + number(noteId));
    }

    private List<Map<String, Object>> discussions(List<ScriptedCommentThreads.Comment> notes) {
        var groups = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (var note : notes) {
            Map<String, Object> node = new HashMap<>();
            node.put("id", note.id());
            node.put("body", note.body());
            if (!missingVisibility.contains(note.id())) node.put("internal", internal.contains(note.id()));
            node.put("system", false);
            node.put("author", Map.of("id", BOT));
            node.put("position", projected(positions.get(note.id())));
            groups.computeIfAbsent(discussionOf(note.id()), ignored -> new ArrayList<>())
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
