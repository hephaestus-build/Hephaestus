package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.Reach;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.RecentWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Materialises {@code inputs/context/recent_authored_work.json}: the developer's own authored pull requests and
 * issues — number, title, URL, repository, state, size and dates — so Hephaestus can name and link the real work, recognise
 * what the conversation is about and bound it in time. Most recently active first. No
 * diffs: one pull request's detail is read on demand from its {@code resource}.
 * Personal context is read for each turn, not cached.
 */
@Component
@RequiredArgsConstructor
public class RecentAuthoredWorkContentSource implements ContentSource {

    public static final String OUTPUT_KEY = ConversationContextPaths.RECENT_AUTHORED_WORK;

    private static final int MAX_PULL_REQUESTS = 20;
    private static final int MAX_ISSUES = 20;
    private final AccountSummaryQuery accounts;
    private final OwnWork own;
    private final ScmConversationWorkQuery work;
    private final ObjectMapper objectMapper;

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
        ObjectNode payload = buildPayload(request.workspaceId(), request.developerId());
        ScmContextJson.nameItems(request.sources(), payload, "sourceId", OUTPUT_KEY);
        try {
            files.put(OUTPUT_KEY, objectMapper.writeValueAsBytes(payload));
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize recent authored work context", e);
        }
    }

    /** Reads the current bounded context; formatted personal copies are not retained between turns. */
    public ObjectNode buildPayload(Long workspaceId, Long developerId) {
        var account = accounts.findAllByIds(List.of(developerId)).get(developerId);
        if (account == null) throw new EntityNotFoundException("Account", developerId.toString());

        ObjectNode root = objectMapper.createObjectNode();
        root.putObject("account").put("displayName", account.displayName());

        // A repository path names a repository only on one instance, and an account without a linked actor there
        // has unknown work, not none: no lists then.
        var actors = work.actors(workspaceId, developerId);
        Reach reach = ScmConversationWorkQuery.reachOf(actors);
        if (reach != Reach.READABLE) {
            root.put("status", "UNAVAILABLE");
            root.put("reason", reach.unknownReason());
            return root;
        }
        List<RecentWork> prs = own.recent(
                actors,
                MAX_PULL_REQUESTS,
                (tool, reader) -> tool.recentChanges(workspaceId, reader, MAX_PULL_REQUESTS),
                recent -> recent.work().lastUpdated());
        List<RecentWork> issues = own.recent(
                actors,
                MAX_ISSUES,
                (tool, reader) -> tool.recentIssues(workspaceId, reader, MAX_ISSUES),
                recent -> recent.work().lastUpdated());

        ArrayNode prArr = root.putArray("pullRequests");
        for (RecentWork recent : prs) {
            Work pr = recent.work();
            ObjectNode node = prArr.addObject();
            node.put("sourceId", pr.id());
            if (pr.codeReadable()) {
                node.put("resource", MergeReadinessContentSource.resourceOf(pr.id()));
                node.put("reviewsResource", ConversationContextPaths.reviewAttempts("pull_request", pr.id()));
            }
            putWork(node, pr);
            node.put("isDraft", pr.draft());
            putDates(node, pr);
            putInstant(node, "mergedAt", pr.mergedAt());
            if (recent.additions() != null) {
                node.put("additions", recent.additions());
                node.put("deletions", recent.deletions());
            }
            if (recent.branch() != null) {
                node.put("branch", recent.branch());
            }
        }

        ArrayNode issueArr = root.putArray("issues");
        for (RecentWork recent : issues) {
            Work issue = recent.work();
            ObjectNode node = issueArr.addObject();
            node.put("sourceId", issue.id());
            node.put("resource", IssueDetailSource.resourceOf(issue.id()));
            node.put("reviewsResource", ConversationContextPaths.reviewAttempts("issue", issue.id()));
            putWork(node, issue);
            putDates(node, issue);
            putStrings(node, "labels", recent.labels());
        }
        return root;
    }

    private static void putWork(ObjectNode node, Work work) {
        node.put("number", work.number());
        node.put("title", work.title());
        putRepository(node, work);
        if (work.url() != null) {
            node.put("url", work.url());
        }
        if (work.state() != null) {
            node.put("state", work.state());
        }
    }

    static void putRepository(ObjectNode node, Work work) {
        if (work.repositoryId() != null || work.repository() != null) {
            node.put("repository", work.repository());
        }
    }

    /** When the work was opened, last changed and closed, as stored; an absent one is not known. */
    static void putDates(ObjectNode node, Work work) {
        putInstant(node, "createdAt", work.createdAt());
        putInstant(node, "updatedAt", work.updatedAt());
        putInstant(node, "closedAt", work.closedAt());
    }

    static void putStrings(ObjectNode node, String key, List<String> values) {
        ArrayNode array = node.putArray(key);
        values.forEach(array::add);
    }

    static void putInstant(ObjectNode node, String key, @Nullable Instant instant) {
        if (instant != null) {
            node.put(key, instant.toString());
        }
    }
}
