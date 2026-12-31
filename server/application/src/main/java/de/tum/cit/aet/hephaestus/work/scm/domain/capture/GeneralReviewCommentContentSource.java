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
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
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
    private final StoredWorkReader stored;

    public GeneralReviewCommentContentSource(
            ObjectMapper objectMapper,
            StoredWorkReader stored,
            DeliveredPullRequestCommentLookup deliveredCommentLookup) {
        this.objectMapper = objectMapper;
        this.stored = stored;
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
        long changeId = metadata.sourceId();
        var change = stored.change(changeId).orElse(null);
        if (change == null || change.work().deletedAt() != null) {
            return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.NOT_FOUND);
        }
        var limitation =
                stored.discussion(changeId).map(StoredDiscussion::limitation).orElse(null);
        ObjectNode root = collect(request, changeId, limitation != null);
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

    private ObjectNode collect(ScmCaptureContext request, long changeId, boolean truncated) {
        long workspaceId = request.workspaceId();
        try {
            Set<Long> postedComments = deliveredCommentLookup
                    .findForPullRequest(workspaceId, changeId, ScmItemEvents.PULL_REQUEST)
                    .general();
            List<StoredMessage> comments = new ArrayList<>(stored.messages(changeId));
            comments.removeIf(comment -> {
                String body = comment.body();
                return body == null
                        || body.isBlank()
                        || ReviewCommand.matches(body)
                        || postedComments.contains(comment.nativeId());
            });
            comments.sort(
                    Comparator.comparing(StoredMessage::createdAt, Comparator.nullsLast(Comparator.naturalOrder())));

            ArrayNode commentArray = objectMapper.createArrayNode();
            for (StoredMessage c : comments) {
                commentArray.add(
                        request.leftOut(c.author())
                                ? toLeftOutComment()
                                : toComment(c, Objects.requireNonNull(c.body())));
            }
            ObjectNode root = objectMapper.createObjectNode();
            root.set("comments", commentArray);
            root.put("truncated", truncated);
            log.debug(
                    "GeneralReviewComments: prId={} emitted={} truncated={}", changeId, commentArray.size(), truncated);
            return root;
        } catch (JacksonException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "General-review-comment collection failed", e);
        }
    }

    private ObjectNode toComment(StoredMessage c, String body) {
        ObjectNode node = objectMapper.createObjectNode();
        CapturedReferences.include(Kind.ISSUE_COMMENT, c.nativeId());
        node.put("nativeId", c.nativeId());
        String author = login(c.author());
        if (author != null) {
            node.put("author", author);
            if (isBot(c.author())) {
                node.put("bot", true);
            }
        }
        if (c.author() != null) {
            node.put("authorId", c.author().getNativeId());
        }
        node.put("body", body);
        if (body.contains(WorkspaceScmProjection.HEPHAESTUS_MARKER)) node.put("quotesHephaestusMarker", true);
        if (c.createdAt() != null) {
            node.put("createdAt", c.createdAt().toString());
        }
        if (c.updatedAt() != null) {
            node.put("updatedAt", c.updatedAt().toString());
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
