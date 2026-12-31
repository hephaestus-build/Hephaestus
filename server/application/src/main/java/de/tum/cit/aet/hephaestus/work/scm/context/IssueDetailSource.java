package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueDetail;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueLimits;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The on-demand {@code inputs/context/issue/<sourceId>.json}: one issue the developer authored or is assigned to, as
 * stored — its body, the latest comments, its place among other issues, and the pull requests the provider records
 * closing it. Published as the {@code resource} of the issue rows in {@code recent_authored_work.json},
 * {@code workspace.json} and {@code activity.json}; anything else gets {@code NOT_FOUND}. It writes no document of its
 * own. It is the stored copy, not a live read.
 */
@Component
@RequiredArgsConstructor
public class IssueDetailSource implements ContentSource {

    /** One item path, which a {@code read} of the turn's context folder stages on demand. */
    private static final Pattern ITEM_KEY = Pattern.compile("inputs/context/issue/([1-9][0-9]{0,18})\\.json");

    private static final int MAX_BODY_CHARS = 4_000;
    private static final int MAX_COMMENTS = 10;
    private static final int MAX_RELATED = 10;
    private static final int MAX_CLOSING_PULL_REQUESTS = 5;
    private static final IssueLimits LIMITS = new IssueLimits(MAX_COMMENTS, MAX_RELATED, MAX_CLOSING_PULL_REQUESTS);

    private final ScmConversationWorkQuery work;
    private final OwnWork own;
    private final ObjectMapper objectMapper;

    /** The on-demand key of one issue's detail, published as the {@code resource} of its rows. */
    public static String resourceOf(long issueId) {
        return ConversationContextPaths.issue(issueId);
    }

    /** The issue id an on-demand key names, if {@code key} is one. */
    public static Optional<Long> issueIdOf(String key) {
        Matcher matcher = ITEM_KEY.matcher(key);
        if (!matcher.matches()) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException invalid) {
            return Optional.empty();
        }
    }

    @Override
    public boolean supports(ConversationContextRequest request) {
        return false;
    }

    @Override
    public boolean required() {
        return false;
    }

    @Override
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        // Read on demand only: no fixed document.
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Optional<JsonNode> read(
            long workspaceId, long accountId, String path, ConversationContextRequest.Sources sources) {
        return issueIdOf(path).map(id -> {
            Set<Work> held = new LinkedHashSet<>();
            ObjectNode document = inspectPayload(workspaceId, accountId, id, held);
            held.forEach(item -> ScmContextJson.nameItem(sources, item, path));
            return document;
        });
    }

    /** One issue the developer authored or is assigned to, in any stored state; {@code NOT_FOUND} otherwise. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public ObjectNode inspect(long workspaceId, long accountId, long issueId) {
        return inspectPayload(workspaceId, accountId, issueId, new LinkedHashSet<>());
    }

    /** The document, with every item whose words it holds added to {@code held}. */
    private ObjectNode inspectPayload(long workspaceId, long accountId, long issueId, Set<Work> held) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("readAt", Instant.now().toString());
        root.put("providerFreshness", "UNKNOWN");
        record Match(Reader reader, IssueDetail issue) {}
        var matches = work.actors(workspaceId, accountId).stream()
                .filter(reader -> !reader.userIds().isEmpty())
                .flatMap(reader -> own.of(reader).issue(workspaceId, reader, issueId, LIMITS).stream()
                        .map(issue -> new Match(reader, issue)))
                .toList();
        if (matches.size() != 1) {
            root.put("status", "NOT_FOUND");
            root.put(
                    "reason",
                    "Hephaestus can show no issue with that sourceId in this workspace. It shows one that this"
                            + " developer authored, or one assigned to them in a repository that they are confirmed to"
                            + " read. Copy the resource of an issue in recent_authored_work.json, workspace.json or"
                            + " activity.json.");
            return root;
        }
        root.put("coverage", ConversationWorkQuery.CONFIRMED_ONLY);
        Match match = matches.getFirst();
        describe(root.putObject("issue"), match.reader().userIds(), match.issue(), held);
        return root;
    }

    private static void describe(ObjectNode node, List<Long> developer, IssueDetail detail, Set<Work> held) {
        Work issue = detail.work();
        held.add(issue);
        node.put("sourceId", issue.id());
        node.put("number", issue.number());
        node.put("title", issue.title());
        node.put("url", issue.url());
        RecentAuthoredWorkContentSource.putRepository(node, issue);
        node.put("state", issue.state());
        if (detail.stateReason() != null) {
            node.put("stateReason", detail.stateReason());
        }
        Person author = issue.author();
        node.put("author", author == null ? null : author.login());
        ArrayNode relation = node.putArray("developerRelation");
        if (isDeveloper(author, developer)) {
            relation.add("AUTHOR");
        }
        ArrayNode assignees = node.putArray("assignees");
        detail.assignees().forEach(assignee -> assignees.add(assignee.login()));
        if (detail.assignees().stream().anyMatch(assignee -> isDeveloper(assignee, developer))) {
            relation.add("ASSIGNEE");
        }
        RecentAuthoredWorkContentSource.putStrings(node, "labels", detail.labels());
        if (detail.milestone() != null) {
            ObjectNode m = node.putObject("milestone").put("title", detail.milestone());
            RecentAuthoredWorkContentSource.putInstant(m, "dueOn", detail.milestoneDueOn());
        }
        RecentAuthoredWorkContentSource.putDates(node, issue);
        String body = detail.body();
        if (body != null && !body.isBlank()) {
            ScmContextJson.putText(node, "body", body, MAX_BODY_CHARS);
        }

        List<Comment> latest = detail.comments();
        boolean commentsCut = latest.size() > MAX_COMMENTS;
        ArrayNode comments = node.putArray("comments");
        // Newest first from the tool; listed oldest first.
        for (Comment comment :
                latest.subList(0, Math.min(latest.size(), MAX_COMMENTS)).reversed()) {
            String words = comment.body();
            if (words == null || words.isBlank()) {
                continue;
            }
            commentsCut |= ScmContextJson.putComment(comments, author, comment, words);
        }
        node.put("commentsStatus", commentsCut ? "TRUNCATED" : detail.discussionWhole() ? "COMPLETE" : "PARTIAL");
        node.put("commentsTotal", detail.commentsCount());

        if (detail.parent() != null) {
            putRelated(node.putObject("parentIssue"), detail.parent(), held);
        }
        ObjectNode subIssues = node.putObject("subIssues");
        if (detail.subIssuesTotal() != null) {
            subIssues.put("total", detail.subIssuesTotal());
        }
        if (detail.subIssuesCompleted() != null) {
            subIssues.put("completed", detail.subIssuesCompleted());
        }
        putRelatedList(subIssues, "items", detail.subIssues(), held);
        putRelatedList(node, "blockedBy", detail.blockedBy(), held);
        putRelatedList(node, "blocking", detail.blocking(), held);

        List<Work> closing = detail.closingChanges();
        ArrayNode closedBy = node.putArray("closingPullRequests");
        for (Work pr : closing.subList(0, Math.min(closing.size(), MAX_CLOSING_PULL_REQUESTS))) {
            ObjectNode entry = closedBy.addObject();
            held.add(pr);
            entry.put("number", pr.number());
            entry.put("title", pr.title());
            entry.put("url", pr.url());
            entry.put("state", pr.state());
            Person prAuthor = pr.author();
            entry.put("author", prAuthor == null ? null : prAuthor.login());
            if (isDeveloper(prAuthor, developer) && pr.codeReadable()) {
                entry.put("resource", MergeReadinessContentSource.resourceOf(pr.id()));
            }
        }
        node.put("closingPullRequestsTruncated", closing.size() > MAX_CLOSING_PULL_REQUESTS);
    }

    private static boolean isDeveloper(@Nullable Person person, List<Long> developer) {
        return person != null && person.id() != null && developer.contains(person.id());
    }

    /** Related issues read in scope, at most {@link #MAX_RELATED}; the tool read one more to tell a cut list. */
    private static void putRelatedList(ObjectNode node, String key, List<Work> inScope, Set<Work> held) {
        ArrayNode array = node.putArray(key);
        inScope.stream().limit(MAX_RELATED).forEach(related -> putRelated(array.addObject(), related, held));
        if (inScope.size() > MAX_RELATED) {
            node.put(key + "Truncated", true);
        }
    }

    private static void putRelated(ObjectNode node, Work related, Set<Work> held) {
        held.add(related);
        node.put("number", related.number());
        node.put("title", related.title());
        node.put("url", related.url());
        node.put("state", related.state());
        RecentAuthoredWorkContentSource.putRepository(node, related);
    }
}
