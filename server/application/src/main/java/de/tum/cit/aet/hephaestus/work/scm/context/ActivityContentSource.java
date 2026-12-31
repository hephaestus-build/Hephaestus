package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.Reach;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Activity;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.GivenReview;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenComment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenCommit;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Materialises {@code inputs/context/activity.json}: what the developer did in the last {@value #WINDOW_DAYS} days,
 * each action dated — the pull requests and issues they opened, merged or closed, the reviews and comments they wrote,
 * and the commits they authored. Their own actions only, in repositories the workspace monitors on its connected
 * instance, the scope Activity counts. Words are their own words, cut short. It
 * lists and dates; it never scores.
 */
@Component
@RequiredArgsConstructor
public class ActivityContentSource implements ContentSource {

    public static final String OUTPUT_KEY = ConversationContextPaths.ACTIVITY;

    static final int WINDOW_DAYS = 14;

    private static final int MAX_WORK = 30;
    private static final int MAX_ROWS = 30;
    private static final int MAX_WORDS_CHARS = 400;

    /** The file's own bound: words go first, then the oldest rows of the longest list, each counted. */
    static final int MAX_CHARS = 32_000;

    private static final List<String> LISTS =
            List.of("pullRequests", "issues", "reviewsGiven", "comments", "inlineComments", "commits");

    private final OwnWork own;
    private final ScmConversationWorkQuery work;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    public boolean supports(ConversationContextRequest request) {
        return true;
    }

    @Override
    public boolean required() {
        return false;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        try {
            ObjectNode payload = buildPayload(request.workspaceId(), request.developerId());
            // The commits are the developer's own.
            ScmContextJson.nameItems(request.sources(), payload, "sourceId", OUTPUT_KEY);
            files.put(OUTPUT_KEY, objectMapper.writeValueAsBytes(payload));
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize activity context", e);
        }
    }

    ObjectNode buildPayload(long workspaceId, long developerId) {
        Instant until = clock.instant();
        Instant since = until.minus(WINDOW_DAYS, ChronoUnit.DAYS);

        ObjectNode root = objectMapper.createObjectNode();
        root.putObject("window")
                .put("since", since.toString())
                .put("until", until.toString())
                .put("days", WINDOW_DAYS);
        root.put(
                "about",
                "The developer's own actions, from Hephaestus's stored copy, newest first. People's "
                        + "reviews they gave are here; Hephaestus's automated practice reviews are not.");

        // A repository path names a repository only on one instance, and an account without a linked actor there
        // has unknown activity, not none: no lists then.
        var actors = work.actors(workspaceId, developerId);
        Reach reach = ScmConversationWorkQuery.reachOf(actors);
        if (reach != Reach.READABLE) {
            root.put("status", "UNAVAILABLE");
            root.put("reason", reach.unknownReason());
            return root;
        }
        root.put("coverage", ConversationWorkQuery.CONFIRMED_ONLY);
        ArrayNode pullRequests = root.putArray("pullRequests");
        ArrayNode issues = root.putArray("issues");
        ArrayNode reviews = root.putArray("reviewsGiven");
        ArrayNode comments = root.putArray("comments");
        ArrayNode inline = root.putArray("inlineComments");
        ArrayNode commits = root.putArray("commits");
        List<Activity> found = actors.stream()
                .filter(reader -> !reader.userIds().isEmpty())
                .map(reader -> own.of(reader).activity(workspaceId, reader, since, MAX_WORK, MAX_ROWS))
                .toList();
        for (Work pr : newest(found, Activity::changes, MAX_WORK, ActivityContentSource::lastAction)) {
            ObjectNode node = workNode(pullRequests.addObject(), pr);
            if (pr.codeReadable()) node.put("resource", MergeReadinessContentSource.resourceOf(pr.id()));
            node.put("isDraft", pr.draft());
            ArrayNode actions = node.putArray("actions");
            action(actions, "OPENED", pr.createdAt(), since);
            action(actions, "MERGED", pr.mergedAt(), since);
            if (!pr.merged()) {
                action(actions, "CLOSED", pr.closedAt(), since);
            }
        }
        for (Work issue : newest(found, Activity::issues, MAX_WORK, ActivityContentSource::lastAction)) {
            ObjectNode node = workNode(issues.addObject(), issue);
            node.put("resource", IssueDetailSource.resourceOf(issue.id()));
            ArrayNode actions = node.putArray("actions");
            action(actions, "OPENED", issue.createdAt(), since);
            action(actions, "CLOSED", issue.closedAt(), since);
        }
        for (GivenReview review : newest(found, Activity::reviews, MAX_ROWS, GivenReview::submittedAt)) {
            ObjectNode node = reviews.addObject();
            ObjectNode on = workNode(node.putObject("pullRequest"), review.on());
            Person author = review.on().author();
            on.put("author", author == null ? null : author.login());
            node.put("state", review.state());
            putText(node, "submittedAt", review.submittedAt());
            node.put("url", review.url());
            putWords(node, review.body());
        }
        for (WrittenComment comment : newest(found, Activity::comments, MAX_ROWS, WrittenComment::createdAt)) {
            ObjectNode node = comments.addObject();
            workNode(node.putObject("on"), comment.on())
                    .put("kind", comment.on().change() ? "PULL_REQUEST" : "ISSUE");
            putText(node, "createdAt", comment.createdAt());
            node.put("url", comment.url());
            putWords(node, comment.body());
        }
        for (WrittenComment comment : newest(found, Activity::inline, MAX_ROWS, WrittenComment::createdAt)) {
            ObjectNode node = inline.addObject();
            workNode(node.putObject("pullRequest"), comment.on());
            node.put("path", comment.path());
            putText(node, "createdAt", comment.createdAt());
            node.put("url", comment.url());
            putWords(node, comment.body());
        }
        for (WrittenCommit commit : newest(found, Activity::commits, MAX_ROWS, WrittenCommit::authoredAt)) {
            ScmContextJson.putCommit(commits.addObject().put("repository", commit.repository()), commit);
        }
        ObjectNode limits = root.putObject("listLimits");
        limits.put("pullRequests", MAX_WORK).put("issues", MAX_WORK);
        LISTS.stream().skip(2).forEach(list -> limits.put(list, MAX_ROWS));
        return fitted(root);
    }

    private static <T> List<T> newest(
            List<Activity> found, Function<Activity, List<T>> rows, int limit, Function<T, @Nullable Instant> time) {
        return OwnWork.newest(found.stream().map(rows).toList(), limit, time);
    }

    private static @Nullable Instant lastAction(Work work) {
        if (work.mergedAt() != null) return work.mergedAt();
        return work.closedAt() != null ? work.closedAt() : work.createdAt();
    }

    private static void putText(ObjectNode node, String key, @Nullable Instant instant) {
        node.put(key, instant == null ? null : instant.toString());
    }

    private static ObjectNode workNode(ObjectNode node, Work work) {
        node.put("sourceId", work.id());
        node.put("number", work.number());
        node.put("title", work.title());
        RecentAuthoredWorkContentSource.putRepository(node, work);
        node.put("url", work.url());
        node.put("state", work.state());
        return node;
    }

    /** Adds the action when it happened inside the window; an older one is not this window's. */
    private static void action(ArrayNode actions, String kind, @Nullable Instant at, Instant since) {
        if (at != null && !at.isBefore(since)) {
            actions.addObject().put("kind", kind).put("at", at.toString());
        }
    }

    private static void putWords(ObjectNode node, @Nullable String words) {
        if (words != null && !words.isBlank()) {
            ScmContextJson.putText(node, "words", words, MAX_WORDS_CHARS);
        }
    }

    /** Leaves out the words first, then the oldest rows of the longest list, each count named in the file. */
    private ObjectNode fitted(ObjectNode root) {
        if (fits(root)) {
            return root;
        }
        LISTS.forEach(list -> root.path(list).forEach(row -> {
            if (row instanceof ObjectNode entry && entry.has("words")) {
                entry.remove(List.of("words", "wordsTruncated"));
                entry.put("wordsNotLoaded", true);
            }
        }));
        ObjectNode omitted = objectMapper.createObjectNode();
        while (!fits(root)) {
            Optional<String> longest = LISTS.stream()
                    .filter(list -> !root.path(list).isEmpty())
                    .max(Comparator.comparingInt(list -> root.path(list).size()));
            if (longest.isEmpty()) {
                break;
            }
            ((ArrayNode) root.path(longest.get()))
                    .remove(root.path(longest.get()).size() - 1);
            omitted.put(longest.get(), omitted.path(longest.get()).asInt() + 1);
        }
        root.set("omittedForSize", omitted);
        return root;
    }

    private boolean fits(JsonNode root) {
        return objectMapper.writeValueAsString(root).length() <= MAX_CHARS;
    }
}
