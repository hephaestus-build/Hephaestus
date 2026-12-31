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
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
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
    private final StoredWorkReader stored;

    public ReviewThreadContentSource(
            ObjectMapper objectMapper, StoredWorkReader stored, DeliveredPullRequestCommentLookup deliveredComments) {
        this.objectMapper = objectMapper;
        this.stored = stored;
        this.deliveredComments = deliveredComments;
    }

    /**
     * @param occasionDecision the submitted review's decision as its occasion retained it; it takes the place of that
     *     review as stored now, which may have been edited since
     * @param missing receives what the record leaves out
     */
    private ObjectNode collect(
            ScmCaptureContext request,
            long changeId,
            ScmCapturedWork metadata,
            @Nullable ObjectNode occasionDecision,
            List<String> missing) {
        long workspaceId = request.workspaceId();
        try {
            var posted = deliveredComments.findForPullRequest(workspaceId, changeId, ScmItemEvents.PULL_REQUEST);
            List<StoredReview> reviews = new ArrayList<>(stored.reviewsOf(changeId));
            reviews.sort(
                    Comparator.comparing(StoredReview::submittedAt, Comparator.nullsLast(Comparator.naturalOrder())));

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
                for (StoredReview review : reviews) {
                    User author = review.author();
                    if (reviewId != null
                            && aboutUserId != null
                            && reviewId == review.id()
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
            for (StoredThread t : stored.threads(changeId)) {
                if (t.comments().stream()
                                .anyMatch(comment -> posted.inlineFeedback().contains(comment.nativeId()))
                        || t.comments().stream()
                                .allMatch(comment -> ReviewCommand.matches(comment.body())
                                        || posted.inline().contains(comment.nativeId()))) {
                    continue;
                }
                threadArray.add(toThread(t));
            }
            root.set("threads", threadArray);

            ArrayNode decisionArray = objectMapper.createArrayNode();
            boolean occasionStaged = occasionDecision == null;
            if (occasionDecision != null) flagMarker(occasionDecision);
            for (StoredReview review : reviews) {
                if (occasionDecision != null && Objects.equals(review.id(), metadata.reviewSourceId())) {
                    if (decides(occasionDecision) && !posted.reviews().contains(review.nativeId()))
                        decisionArray.add(occasionDecision);
                    occasionStaged = true;
                    continue;
                }
                if (decides(review.decision(), review.body())
                        && !posted.reviews().contains(review.nativeId())) {
                    CapturedReferences.include(Kind.REVIEW_DECISION, review.nativeId());
                    ObjectNode decision = decision(review);
                    if (request.leftOut(review.author())) {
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
            root.set("reviewDecisions", decisionArray);
            // A withdrawn or replaced decision may be gone, so this list is no event history.
            root.put("decisionHistoryComplete", false);

            log.debug(
                    "ReviewThreads: prId={} threads={} decisions={}",
                    changeId,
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
        long changeId = metadata.sourceId();
        var change = stored.change(changeId).orElse(null);
        if (change == null || change.work().deletedAt() != null) {
            return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.NOT_FOUND);
        }
        var occasion = request.occasion();
        var limitation =
                stored.discussion(changeId).map(StoredDiscussion::limitation).orElse(null);
        List<String> missing = new ArrayList<>();
        if (limitation != null) missing.add(limitation);
        ObjectNode root = collect(request, changeId, metadata, occasion == null ? null : occasion.decision(), missing);
        if (occasion != null) {
            JsonNode decision = occasion.record().get("review_decision");
            if (decision != null) root.set("review_decision", decision);
        } else if (change.reviewDecision() != null) {
            root.put("review_decision", change.reviewDecision());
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

    private ObjectNode toThread(StoredThread t) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("id", t.id());
        if (t.path() != null) node.put("path", t.path());
        if (t.line() != null) node.put("line", t.line());
        node.put("state", t.resolved() ? "RESOLVED" : "UNRESOLVED");
        String resolver = t.resolvedBy();
        if (resolver != null && !resolver.isBlank()) node.put("resolvedBy", resolver);
        if (t.resolvedAt() != null) node.put("resolvedAt", t.resolvedAt().toString());
        if (t.outdated() != null) node.put("outdated", t.outdated());
        if (t.createdAt() != null) node.put("createdAt", t.createdAt().toString());
        return node;
    }

    /**
     * A submitted review's decision as {@link #decision} reads it in the transaction that records the review's
     * occasion. {@code observedAt} is when Hephaestus stored it, not a provider time.
     */
    public static ObjectNode occasionDecision(StoredReview review, Instant observedAt) {
        ObjectNode node = decision(review);
        node.put("observedAt", observedAt.toString());
        return node;
    }

    private static boolean decides(ObjectNode decision) {
        StoredReview.State state;
        try {
            state = StoredReview.State.valueOf(decision.path("state").asString(""));
        } catch (IllegalArgumentException unknown) {
            return false;
        }
        return decides(state, decision.path("body").asString(""));
    }

    private static boolean decides(StoredReview.State state, @Nullable String body) {
        if (state == StoredReview.State.PENDING || state == StoredReview.State.UNKNOWN) return false;
        // A COMMENTED review with no body is the container of inline comments — GitHub's
        // batch, or the row GitLab's sync makes per discussion and author — and its
        // substance is already in comments.json. Listing it here would be a decision that
        // decided nothing.
        return state != StoredReview.State.COMMENTED || !isBlank(body);
    }

    private static ObjectNode decision(StoredReview review) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("nativeId", review.nativeId());
        node.put("state", review.decision().name());
        if (review.dismissed()) {
            node.put("dismissed", true);
        }
        String author = login(review.author());
        if (author != null) {
            node.put("author", author);
            if (review.author() != null && review.author().getType() == User.Type.BOT) {
                node.put("bot", true);
            }
        }
        if (review.author() != null) {
            node.put("authorId", review.author().getNativeId());
        }
        if (review.commit() != null) {
            node.put("commitId", review.commit());
        }
        if (review.updatedAt() != null) {
            node.put("updatedAt", review.updatedAt().toString());
        }
        // Keep raw dates so the review can order each reviewer's decisions.
        if (review.submittedAt() != null) {
            node.put("submittedAt", review.submittedAt().toString());
        }
        if (!isBlank(review.body())) {
            node.put("body", review.body());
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
