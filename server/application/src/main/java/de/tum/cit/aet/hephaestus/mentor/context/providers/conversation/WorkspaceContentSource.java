package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.Reach;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The developer's open assigned issues and the review requests that wait for them, with the age of each pull request,
 * in one document so that Hephaestus reads them with one call. Each assigned issue names its detail as {@code resource}.
 */
// Personal workspace context is read per turn; it must not enter a shared formatted-content cache.
@Component
@RequiredArgsConstructor
public class WorkspaceContentSource implements ContentSource {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceContentSource.class);

    /** Workspace-relative output key. Whitelisted in {@code ConversationContextKeys#ALLOWED_OUTPUT_KEYS}. */
    public static final String OUTPUT_KEY = OUTPUT_PREFIX + "workspace.json";

    /** The most assigned issues and the most review requests listed; a longer list is marked truncated. */
    static final int MAX_LISTED = 30;

    private final AccountSummaryQuery accounts;
    private final Workspaces workspaceSummaries;
    private final ConversationWorkQuery queryRepository;
    private final ObjectMapper objectMapper;

    @Override
    public boolean supports(ConversationContextRequest request) {
        return true;
    }

    @Override
    public boolean required() {
        return false;
    }

    // Each adapter call opens its own read transaction. A database error must not abort the other list read.
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        ObjectNode payload = request.access() == ConversationContextRequest.Access.FULL
                ? buildPayload(request.workspaceId(), request.developerId())
                : description(request.workspaceId());
        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize workspace context", e);
        }
        payload.findValues("sourceId").forEach(id -> request.sources().scmItem(id.asLong(), OUTPUT_KEY));
        files.put(OUTPUT_KEY, bytes);
    }

    private ObjectNode description(Long workspaceId) {
        var workspace = workspaceSummaries
                .find(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId.toString()));

        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode workspaceNode = root.putObject("workspace");
        workspaceNode.put("slug", workspace.slug());
        workspaceNode.put("displayName", workspace.displayName());
        return root;
    }

    /** Reads the current context; formatted personal copies are not retained between turns. */
    public ObjectNode buildPayload(Long workspaceId, Long developerId) {
        var account = accounts.findAllByIds(List.of(developerId)).get(developerId);
        if (account == null) throw new EntityNotFoundException("Account", developerId.toString());
        ObjectNode root = description(workspaceId);
        root.putObject("user").put("name", account.displayName());

        // Work that Hephaestus cannot read is unknown, not none: no lists then.
        Reach reach = queryRepository.reach(workspaceId, developerId);
        if (reach != Reach.READABLE) {
            root.put("status", "UNAVAILABLE");
            root.put("reason", reach.unknownReason());
            return root;
        }
        root.put("coverage", ConversationWorkQuery.CONFIRMED_ONLY);
        addList(
                root,
                "assignedIssues",
                () -> addAssignedIssues(root, queryRepository.findAssignedOpenIssues(workspaceId, developerId)));
        addList(
                root,
                "pendingReviewRequests",
                () -> addPendingReviewRequests(
                        root, queryRepository.findPendingReviewRequestPrs(workspaceId, developerId)));

        return root;
    }

    private static void addList(ObjectNode root, String name, Runnable read) {
        try {
            read.run();
        } catch (RuntimeException e) {
            log.warn(
                    "Conversation workspace list unavailable: list={}, failure={}",
                    name,
                    e.getClass().getSimpleName());
            root.remove(name);
            root.remove(name + "Truncated");
            root.withObjectProperty("unavailableLists").put(name, "UNAVAILABLE");
        }
    }

    private void addAssignedIssues(ObjectNode root, List<ConversationWorkQuery.AssignedIssue> issues) {
        ArrayNode arr = root.putArray("assignedIssues");
        root.put("assignedIssuesTruncated", issues.size() > MAX_LISTED);
        for (var issue : issues.subList(0, Math.min(issues.size(), MAX_LISTED))) {
            ObjectNode node = arr.addObject();
            node.put("sourceId", issue.id());
            node.put("resource", ConversationContextPaths.issue(issue.id()));
            node.put("number", issue.number());
            node.put("title", issue.title());
            node.put("url", issue.url());
            if (issue.repository() != null) node.put("repository", issue.repository());
            if (issue.milestoneTitle() != null) node.put("milestoneTitle", issue.milestoneTitle());
            putInstant(node, "milestoneDueOn", issue.milestoneDueOn());
            putInstant(node, "createdAt", issue.createdAt());
            putInstant(node, "updatedAt", issue.updatedAt());
            ArrayNode labels = node.putArray("labels");
            issue.labels().forEach(labels::add);
        }
    }

    private void addPendingReviewRequests(ObjectNode root, List<ConversationWorkQuery.RequestedReview> reviews) {
        ArrayNode arr = root.putArray("pendingReviewRequests");
        root.put("pendingReviewRequestsTruncated", reviews.size() > MAX_LISTED);
        Instant now = Instant.now();
        for (var review : reviews.subList(0, Math.min(reviews.size(), MAX_LISTED))) {
            ObjectNode node = arr.addObject();
            node.put("sourceId", review.id());
            node.put("prNumber", review.number());
            node.put("prTitle", review.title());
            node.put("url", review.url());
            if (review.author() != null) node.put("author", review.author());
            if (review.repository() != null) node.put("repository", review.repository());
            // When the review was requested is not stored; the pull request's age is.
            Instant created = review.createdAt();
            if (created != null) {
                node.put("prCreatedAt", created.toString());
                node.put("prOpenDays", Duration.between(created, now).toDays());
            }
        }
    }

    private static void putInstant(ObjectNode node, String key, @Nullable Instant instant) {
        if (instant != null) node.put(key, instant.toString());
    }
}
