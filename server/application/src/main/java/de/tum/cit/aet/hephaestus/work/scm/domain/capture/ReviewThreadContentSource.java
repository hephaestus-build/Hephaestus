package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureContext.OUTPUT_PREFIX;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.context.WorkspaceScmProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import java.time.Instant;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@Order(200)
public class ReviewThreadContentSource {

    public static final SourceKind KIND = new SourceKind("scm.review-threads");

    public Set<SourceKind> sourceKinds() {
        return Set.of(KIND);
    }

    public SourceKind sourceKindFor(String path) {
        var recordSource = ScmCitableTexts.recordSource(path);
        if (recordSource != null && sourceKinds().contains(recordSource)) return recordSource;
        return KIND;
    }

    private static final Logger log = LoggerFactory.getLogger(ReviewThreadContentSource.class);

    static final String FILE_NAME = "review_threads.json";

    private final ObjectMapper objectMapper;
    private final DeliveredPullRequestCommentLookup deliveredComments;
    private final PullRequestRepository pullRequestRepository;
    private final PullRequestReviewThreadRepository threadRepository;
    private final PullRequestReviewRepository reviewRepository;
    private final ErasedGitLabReviews erasedReviews;

    public ReviewThreadContentSource(
            ObjectMapper objectMapper,
            PullRequestRepository pullRequestRepository,
            PullRequestReviewThreadRepository threadRepository,
            PullRequestReviewRepository reviewRepository,
            DeliveredPullRequestCommentLookup deliveredComments,
            ErasedGitLabReviews erasedReviews) {
        this.objectMapper = objectMapper;
        this.deliveredComments = deliveredComments;
        this.pullRequestRepository = pullRequestRepository;
        this.threadRepository = threadRepository;
        this.reviewRepository = reviewRepository;
        this.erasedReviews = erasedReviews;
    }

    /**
     * @param occasionDecision the submitted review's decision as its occasion retained it; it takes the place of that
     *     review as stored now, which may have been edited since
     * @param missing receives what the record leaves out
     */
    private ObjectNode collect(
            ScmCaptureContext request,
            long pullRequestId,
            ScmCapturedWork metadata,
            @Nullable ObjectNode occasionDecision,
            List<String> missing) {
        long workspaceId = request.workspaceId();
        var kind = Objects.requireNonNull(request.pinned().integration()).kind();
        try {
            var posted = deliveredComments.findForPullRequest(workspaceId, pullRequestId, ScmItemEvents.PULL_REQUEST);
            List<Long> threadIds =
                    new ArrayList<>(threadRepository.findRecentIdsByPullRequestId(pullRequestId, Pageable.unpaged()));
            List<PullRequestReviewThread> threads =
                    threadIds.isEmpty() ? List.of() : threadRepository.findAllByIdWithResolvedBy(threadIds);
            // An erased reviewer's GitLab review is no one's decision, so it is no decision here (#6209).
            List<PullRequestReview> reviews =
                    new ArrayList<>(erasedReviews.without(reviewRepository.findRecentByPullRequestIdWithAuthor(
                            pullRequestId,
                            IntegrationKind.GITLAB.equals(kind),
                            Set.of(PullRequestReview.State.PENDING, PullRequestReview.State.UNKNOWN),
                            Pageable.unpaged())));
            reviews.sort(Comparator.comparing(
                    PullRequestReview::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder())));

            ObjectNode root = objectMapper.createObjectNode();
            if (occasionDecision != null) {
                // The reviewer as the occasion named them; a later rename does not change who the feedback is about.
                if (occasionDecision.has("author") && occasionDecision.has("authorId")) {
                    ObjectNode recipient = root.putObject("reviewRecipient");
                    recipient.set("author", occasionDecision.get("author"));
                    recipient.set("authorId", occasionDecision.get("authorId"));
                }
            } else if (metadata.reviewSourceId() != null) {
                Long reviewId = metadata.reviewSourceId();
                Long aboutUserId = metadata.reviewerUserId();
                for (PullRequestReview review : reviews) {
                    User author = review.getAuthor();
                    if (reviewId != null
                            && aboutUserId != null
                            && reviewId.equals(review.getId())
                            && author != null
                            && aboutUserId.equals(author.getId())) {
                        ObjectNode recipient = root.putObject("reviewRecipient");
                        recipient.put("author", author.getLogin());
                        recipient.put("authorId", author.getNativeId());
                        break;
                    }
                }
            }

            ArrayNode threadArray = objectMapper.createArrayNode();
            for (PullRequestReviewThread t : threads) {
                if (t == null
                        || isHephaestusThread(t, posted.inlineFeedback())
                        || t.getComments().stream()
                                .filter(comment ->
                                        IntegrationKind.GITLAB.equals(kind) || submitted(comment, pullRequestId))
                                .allMatch(comment -> ReviewCommand.matches(comment.getBody())
                                        || delivered(posted.inline(), comment.getNativeId()))) {
                    continue;
                }
                threadArray.add(toThread(t));
            }
            root.set("threads", threadArray);

            ArrayNode decisionArray = objectMapper.createArrayNode();
            boolean occasionStaged = occasionDecision == null;
            if (occasionDecision != null) flagMarker(occasionDecision);
            for (PullRequestReview review : reviews) {
                if (review == null || review.getState() == null) {
                    continue;
                }
                if (occasionDecision != null && Objects.equals(review.getId(), metadata.reviewSourceId())) {
                    if (decides(occasionDecision) && !delivered(posted.reviews(), review.getNativeId()))
                        decisionArray.add(occasionDecision);
                    occasionStaged = true;
                    continue;
                }
                if (decides(review.getState(), review.getBody())
                        && !delivered(posted.reviews(), review.getNativeId())) {
                    CapturedReferences.include(Kind.REVIEW_DECISION, review.getNativeId());
                    ObjectNode decision = decision(review);
                    if (request.leftOut(review.getAuthor())) {
                        leaveOutWords(decision);
                        if (!missing.contains(LeftOutWords.LIMITATION)) missing.add(LeftOutWords.LIMITATION);
                    }
                    decisionArray.add(decision);
                }
            }
            if (!occasionStaged
                    && occasionDecision != null
                    && decides(occasionDecision)
                    && !posted.reviews()
                            .contains(occasionDecision.path("nativeId").asLong())) decisionArray.add(occasionDecision);
            // GitLab withdraws an approval in place. Its submission time dates the approval, and
            // the sync time cannot date the withdrawal. A GitHub dismissal can also hide a request.
            if (IntegrationKind.GITLAB.equals(kind)) {
                for (var row : decisionArray) {
                    if (row instanceof ObjectNode decision
                            && "DISMISSED".equals(decision.path("state").asString())) {
                        decision.put("state", "APPROVED").put("dismissed", true);
                    }
                }
            }
            root.set("reviewDecisions", decisionArray);
            // A withdrawn or replaced decision may be gone, so this list is no event history.
            root.put("decisionHistoryComplete", false);

            log.debug(
                    "ReviewThreads: prId={} threads={} decisions={}",
                    pullRequestId,
                    threadArray.size(),
                    decisionArray.size());
            return root;
        } catch (JacksonException e) {
            throw new ItemCaptureException(ItemCaptureCode.STORED_RECORD_INVALID, "Review-thread collection failed", e);
        }
    }

    public CaptureContribution capture(ScmCaptureContext request, Set<SourceKind> selectedKinds) {
        if (!selectedKinds.contains(KIND) || !request.pullRequest()) {
            return CaptureContribution.empty();
        }
        var metadata = request.work();
        long pullRequestId = metadata.sourceId();
        var pullRequest = pullRequestRepository.findById(pullRequestId).orElse(null);
        if (pullRequest == null || pullRequest.getDeletedAt() != null) {
            return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.NOT_FOUND);
        }
        var occasion = request.occasion();
        var limitation = request.discussionLimitation(pullRequest);
        List<String> missing = new ArrayList<>();
        if (limitation != null) missing.add(limitation);
        ObjectNode root =
                collect(request, pullRequestId, metadata, occasion == null ? null : occasion.decision(), missing);
        if (occasion != null) {
            JsonNode decision = occasion.record().get("review_decision");
            if (decision != null) root.set("review_decision", decision);
        } else if (pullRequest.getReviewDecision() != null) {
            root.put("review_decision", pullRequest.getReviewDecision().name());
        }
        root.put("truncated", limitation != null);
        boolean empty = root.path("threads").isEmpty()
                && root.path("reviewDecisions").isEmpty()
                && !root.has("review_decision");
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
                Map.of(KIND, empty ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY),
                Map.of(),
                Map.of(),
                null,
                missing.isEmpty() ? Map.of() : Map.of(KIND, missing),
                List.of(),
                List.of(),
                ScmCitableTexts.files(files, this::sourceKindFor, objectMapper));
    }

    private static boolean delivered(Set<Long> posted, @Nullable Long nativeId) {
        return nativeId != null && posted.contains(nativeId);
    }

    private static boolean submitted(PullRequestReviewComment comment, long pullRequestId) {
        var review = comment.getReview();
        if (review == null || !Objects.equals(review.getProviderId(), comment.getProviderId())) return false;
        var pull = review.getPullRequest();
        return pull != null
                && Objects.equals(pull.getId(), pullRequestId)
                && review.getState() != null
                && review.getState() != PullRequestReview.State.PENDING
                && review.getState() != PullRequestReview.State.UNKNOWN;
    }

    private static boolean isHephaestusThread(PullRequestReviewThread thread, Set<Long> posted) {
        return thread.getComments().stream().anyMatch(comment -> delivered(posted, comment.getNativeId()));
    }

    private ObjectNode toThread(PullRequestReviewThread t) {
        ObjectNode node = objectMapper.createObjectNode();
        if (t.getId() != null) {
            node.put("id", t.getId());
        }
        if (t.getPath() != null) {
            node.put("path", t.getPath());
        }
        if (t.getLine() != null) {
            node.put("line", t.getLine());
        }
        node.put("state", t.getState() == null ? "UNRESOLVED" : t.getState().name());
        String resolver = login(t.getResolvedBy());
        if (resolver != null) {
            node.put("resolvedBy", resolver);
        }
        if (t.getResolvedAt() != null) {
            node.put("resolvedAt", t.getResolvedAt().toString());
        }
        if (t.getOutdated() != null) {
            node.put("outdated", t.getOutdated());
        }
        if (t.getCreatedAt() != null) {
            node.put("createdAt", t.getCreatedAt().toString());
        }
        return node;
    }

    /**
     * A submitted review's decision as {@link #decision} reads it in the transaction that records the review's
     * occasion. {@code observedAt} is when Hephaestus stored it, not a provider time.
     */
    public static ObjectNode occasionDecision(PullRequestReview review, Instant observedAt) {
        ObjectNode node = decision(review);
        node.put("observedAt", observedAt.toString());
        return node;
    }

    private static boolean decides(ObjectNode decision) {
        PullRequestReview.State state;
        try {
            state = PullRequestReview.State.valueOf(decision.path("state").asString(""));
        } catch (IllegalArgumentException unknown) {
            return false;
        }
        return decides(state, decision.path("body").asString(""));
    }

    private static boolean decides(PullRequestReview.State state, @Nullable String body) {
        if (state == PullRequestReview.State.PENDING || state == PullRequestReview.State.UNKNOWN) return false;
        // A COMMENTED review with no body is the container of inline comments — GitHub's
        // batch, or the row GitLab's sync makes per discussion and author — and its
        // substance is already in comments.json. Listing it here would be a decision that
        // decided nothing.
        return state != PullRequestReview.State.COMMENTED || !isBlank(body);
    }

    private static ObjectNode decision(PullRequestReview review) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("nativeId", review.getNativeId());
        node.put("state", review.getState().name());
        if (review.isDismissed()) {
            node.put("dismissed", true);
        }
        String author = login(review.getAuthor());
        if (author != null) {
            node.put("author", author);
            if (review.getAuthor() != null && review.getAuthor().getType() == User.Type.BOT) {
                node.put("bot", true);
            }
        }
        if (review.getAuthor() != null) {
            node.put("authorId", review.getAuthor().getNativeId());
        }
        if (review.getCommitId() != null) {
            node.put("commitId", review.getCommitId());
        }
        if (review.getUpdatedAt() != null) {
            node.put("updatedAt", review.getUpdatedAt().toString());
        }
        // Keep raw dates so the review can order each reviewer's decisions.
        if (review.getSubmittedAt() != null) {
            node.put("submittedAt", review.getSubmittedAt().toString());
        }
        if (!isBlank(review.getBody())) {
            node.put("body", review.getBody());
            flagMarker(node);
        }
        return node;
    }

    /**
     * A reviewer who refuses: the decision's state stays in its place, with nothing that leads to its author. A body
     * becomes the neutral marker. Without its author and time a decision cannot be placed, so the source is partial
     * even when the decision has no body.
     */
    private static void leaveOutWords(ObjectNode decision) {
        boolean hadWords = !isBlank(decision.path("body").asString(""));
        decision.retain("state", "dismissed");
        if (hadWords) decision.put("body", LeftOutWords.MARKER);
    }

    private static void flagMarker(ObjectNode node) {
        if (node.path("body").asString("").contains(WorkspaceScmProjection.HEPHAESTUS_MARKER))
            node.put("quotesHephaestusMarker", true);
    }

    private static boolean isBlank(@Nullable String text) {
        return text == null || text.isBlank();
    }

    private static @Nullable String login(@Nullable User user) {
        if (user == null) {
            return null;
        }
        String login = user.getLogin();
        return (login != null && !login.isBlank()) ? login : null;
    }
}
