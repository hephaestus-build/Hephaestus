package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureContext.OUTPUT_PREFIX;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.context.WorkspaceScmProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@Order(210)
public class GeneralReviewCommentContentSource {

    public static final SourceKind KIND = new SourceKind("scm.general-review-comments");

    public Set<SourceKind> sourceKinds() {
        return Set.of(KIND);
    }

    public SourceKind sourceKindFor(String path) {
        var recordSource = ScmCitableTexts.recordSource(path);
        if (recordSource != null && sourceKinds().contains(recordSource)) return recordSource;
        return KIND;
    }

    private static final Logger log = LoggerFactory.getLogger(GeneralReviewCommentContentSource.class);

    static final String FILE_NAME = "general_comments.json";

    private final ObjectMapper objectMapper;
    private final DeliveredPullRequestCommentLookup deliveredCommentLookup;
    private final IssueCommentRepository issueCommentRepository;
    private final PullRequestRepository pullRequestRepository;

    public GeneralReviewCommentContentSource(
            ObjectMapper objectMapper,
            IssueCommentRepository issueCommentRepository,
            PullRequestRepository pullRequestRepository,
            DeliveredPullRequestCommentLookup deliveredCommentLookup) {
        this.objectMapper = objectMapper;
        this.issueCommentRepository = issueCommentRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.deliveredCommentLookup = deliveredCommentLookup;
    }

    /**
     * Derives completeness/emptiness from the payload itself rather than the default: the file is
     * always written, even with zero comments, so the default's file-presence check would report
     * NON_EMPTY on an empty result.
     */
    public CaptureContribution capture(ScmCaptureContext request, Set<SourceKind> selectedKinds) {
        if (!selectedKinds.contains(KIND) || !request.pullRequest()) {
            return CaptureContribution.empty();
        }
        var metadata = request.work();
        // A missing key is a malformed job; failing loud avoids silently telling the model there
        // were no comments (as ReviewThreadContentSource does for its own metadata key).
        Long pullRequestId = metadata.sourceId();
        if (pullRequestId == null) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID,
                    "Review-comment collection has no pull_request_id: jobId=" + request.jobId());
        }
        var pullRequest = pullRequestRepository.findById(pullRequestId).orElse(null);
        if (pullRequest == null || pullRequest.getDeletedAt() != null) {
            return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.NOT_FOUND);
        }
        var limitation = request.discussionLimitation(pullRequest);
        ObjectNode root = collect(request, pullRequestId, limitation != null);
        List<String> missing = new ArrayList<>();
        if (limitation != null) missing.add(limitation);
        if (LeftOutWords.in(root.path("comments"), "body")) missing.add(LeftOutWords.LIMITATION);
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put(
                OUTPUT_PREFIX + FILE_NAME,
                objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root));
        return new CaptureContribution(
                files,
                Map.of(KIND, missing.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(KIND, root.path("comments").isEmpty() ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY),
                Map.of(),
                Map.of(),
                null,
                missing.isEmpty() ? Map.of() : Map.of(KIND, missing),
                List.of(),
                List.of(),
                ScmCitableTexts.files(files, this::sourceKindFor, objectMapper));
    }

    private ObjectNode collect(ScmCaptureContext request, long pullRequestId, boolean truncated) {
        long workspaceId = request.workspaceId();
        try {
            Set<Long> postedComments = deliveredCommentLookup
                    .findForPullRequest(workspaceId, pullRequestId, ScmItemEvents.PULL_REQUEST)
                    .general();
            List<IssueComment> comments = new ArrayList<>(
                    issueCommentRepository.findRecentByIssueIdWithAuthor(pullRequestId, Pageable.unpaged()));
            comments.removeIf(comment -> {
                String body = comment == null ? null : comment.getBody();
                return body == null
                        || body.isBlank()
                        || ReviewCommand.matches(body)
                        || (comment.getNativeId() != null && postedComments.contains(comment.getNativeId()));
            });
            comments.sort(
                    Comparator.comparing(IssueComment::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())));

            ArrayNode commentArray = objectMapper.createArrayNode();
            for (IssueComment c : comments) {
                commentArray.add(
                        request.leftOut(c.getAuthor())
                                ? toLeftOutComment()
                                : toComment(c, Objects.requireNonNull(c.getBody())));
            }
            ObjectNode root = objectMapper.createObjectNode();
            root.set("comments", commentArray);
            root.put("truncated", truncated);
            log.debug(
                    "GeneralReviewComments: prId={} emitted={} truncated={}",
                    pullRequestId,
                    commentArray.size(),
                    truncated);
            return root;
        } catch (JacksonException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "General-review-comment collection failed", e);
        }
    }

    private ObjectNode toComment(IssueComment c, String body) {
        ObjectNode node = objectMapper.createObjectNode();
        CapturedReferences.include(Kind.ISSUE_COMMENT, c.getNativeId());
        node.put("nativeId", c.getNativeId());
        String author = login(c.getAuthor());
        if (author != null) {
            node.put("author", author);
            if (isBot(c.getAuthor())) {
                node.put("bot", true);
            }
        }
        if (c.getAuthor() != null) {
            node.put("authorId", c.getAuthor().getNativeId());
        }
        node.put("body", body);
        if (body.contains(WorkspaceScmProjection.HEPHAESTUS_MARKER)) node.put("quotesHephaestusMarker", true);
        if (c.getCreatedAt() != null) {
            node.put("createdAt", c.getCreatedAt().toString());
        }
        if (c.getUpdatedAt() != null) {
            node.put("updatedAt", c.getUpdatedAt().toString());
        }
        return node;
    }

    /** A message whose author refuses: only that it stands here, with nothing that leads to its author. */
    private ObjectNode toLeftOutComment() {
        return objectMapper.createObjectNode().put("body", LeftOutWords.MARKER);
    }

    private static boolean isBot(@Nullable User user) {
        return user != null && user.getType() == User.Type.BOT;
    }

    private static @Nullable String login(@Nullable User user) {
        if (user == null) {
            return null;
        }
        String login = user.getLogin();
        return (login != null && !login.isBlank()) ? login : null;
    }
}
