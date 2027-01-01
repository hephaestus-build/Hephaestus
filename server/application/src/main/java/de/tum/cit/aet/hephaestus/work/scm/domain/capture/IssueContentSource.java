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
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueEvidenceVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

// Missing, tombstoned, or changed issues make capture unavailable; empty content could create false positives.
@Component
@ConditionalOnServerRole
public class IssueContentSource {

    public static final SourceKind CORE = new SourceKind("scm.issue.core");
    public static final SourceKind COMMENTS = new SourceKind("scm.issue.comments");

    public Set<SourceKind> sourceKinds() {
        return Set.of(CORE, COMMENTS);
    }

    public SourceKind sourceKindFor(String path) {
        var recordSource = ScmCitableTexts.recordSource(path);
        if (recordSource != null && sourceKinds().contains(recordSource)) return recordSource;
        return path.endsWith("comments.json") ? COMMENTS : CORE;
    }

    private static final Logger log = LoggerFactory.getLogger(IssueContentSource.class);

    private final ObjectMapper objectMapper;

    private final StoredWorkReader stored;
    private final IssueEvidenceVersion revisions;

    public IssueContentSource(ObjectMapper objectMapper, StoredWorkReader stored, IssueEvidenceVersion revisions) {
        this.objectMapper = objectMapper;
        this.stored = stored;
        this.revisions = revisions;
    }

    @Transactional(readOnly = true)
    public CaptureContribution capture(ScmCaptureContext request, Set<SourceKind> selectedKinds) {
        ScmCaptureContext capture = request;
        var metadata = capture.work();
        long issueId = metadata.sourceId();
        StoredIssue issue = stored.issue(issueId).orElse(null);
        if (issue == null || issue.work().deletedAt() != null) {
            return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.NOT_FOUND);
        }
        // Source absence codes belong to a versioned contract. A stale admission uses NOT_FOUND.
        if (!capture.pinned().version().equals(revisions.of(capture.workspaceId(), issue)))
            return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.NOT_FOUND);
        Map<String, byte[]> files = new LinkedHashMap<>();
        Map<SourceKind, SourceCompleteness> completeness = new HashMap<>();
        Map<SourceKind, Instant> observedAt = new HashMap<>();
        Map<SourceKind, SourceContentState> contentStates = new HashMap<>();
        Map<SourceKind, List<String>> limitations = new HashMap<>();

        if (selectedKinds.contains(CORE)) {
            ObjectNode meta = workRecord(issue, metadata);
            writeJson(files, "metadata.json", meta);
            // The description as written, for quoting; metadata.json carries it escaped, for
            // programs.
            files.put(
                    OUTPUT_PREFIX + "description.md",
                    Objects.requireNonNullElse(issue.work().body(), "").getBytes(StandardCharsets.UTF_8));
            completeness.put(CORE, SourceCompleteness.COMPLETE);
            var syncedAt = issue.work().syncedAt();
            if (syncedAt != null) observedAt.put(CORE, syncedAt);
        }

        int commentCount = 0;
        if (selectedKinds.contains(COMMENTS)) {
            List<StoredMessage> ordered = revisions.reviewedComments(capture.workspaceId(), issueId);
            ArrayNode commentsArr = objectMapper.createArrayNode();
            boolean wordsLeftOut = false;
            for (StoredMessage c : ordered) {
                ObjectNode cn = objectMapper.createObjectNode();
                commentsArr.add(cn);
                var author = c.author();
                if (capture.leftOut(author)) {
                    // The marker keeps its place in the order, with nothing that leads to its author.
                    cn.put("body", LeftOutWords.MARKER);
                    wordsLeftOut = true;
                    continue;
                }
                CapturedReferences.include(Kind.ISSUE_COMMENT, c.nativeId());
                cn.put("native_id", c.nativeId());
                cn.put("author", author == null ? null : author.getLogin());
                cn.put("author_id", author == null ? null : author.getNativeId());
                if (author != null && author.getType() == User.Type.BOT) {
                    cn.put("bot", true);
                }
                cn.put("created_at", c.createdAt() != null ? c.createdAt().toString() : null);
                cn.put("updated_at", c.updatedAt() != null ? c.updatedAt().toString() : null);
                cn.put("body", c.body());
            }
            commentCount = ordered.size();
            var limitation =
                    stored.discussion(issueId).map(StoredDiscussion::limitation).orElse(null);
            List<String> missing = new ArrayList<>();
            if (limitation != null) missing.add(limitation);
            if (wordsLeftOut) missing.add(LeftOutWords.LIMITATION);
            if (!missing.isEmpty()) limitations.put(COMMENTS, missing);
            writeJson(files, "comments.json", commentsArr);
            completeness.put(COMMENTS, missing.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
            contentStates.put(COMMENTS, ordered.isEmpty() ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY);
        }

        log.debug(
                "Issue context built: issueId={}, number={}, comments={}, jobId={}",
                issueId,
                issue.work().number(),
                commentCount,
                capture.jobId());
        return new CaptureContribution(
                files,
                completeness,
                Map.of(),
                observedAt,
                Map.of(),
                contentStates,
                Map.of(),
                Map.of(),
                null,
                limitations,
                List.of(),
                List.of(),
                ScmCitableTexts.files(files, this::sourceKindFor, objectMapper));
    }

    private void writeJson(Map<String, byte[]> files, String name, Object node) {
        try {
            files.put(
                    OUTPUT_PREFIX + name,
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(node));
        } catch (JacksonException e) {
            // The serializer's message can quote the record, so the capture's message names only the file.
            throw new ItemCaptureException(ItemCaptureCode.STORED_RECORD_INVALID, "Failed to serialize " + name, e);
        }
    }

    /**
     * The issue's work record, {@code context/metadata.json}, as the practice runner reads it
     * ({@code WORK_RECORDS["scm.issue"]} in {@code lib/contract.ts}).
     */
    public static ObjectNode workRecord(StoredIssue issue, ScmCapturedWork metadata) {
        var work = issue.work();
        var author = work.author();
        var children = issue.children();
        ObjectNode meta = JsonNodeFactory.instance.objectNode();
        meta.put("issue_number", work.number());
        meta.put("title", work.title());
        meta.put("body", Objects.requireNonNullElse(work.body(), ""));
        meta.put("state", work.state() != null ? work.state().name() : "UNKNOWN");
        meta.put("state_reason", issue.stateReason());
        meta.put("html_url", work.url());
        meta.put("repository_full_name", metadata.repositoryPath());
        // Keep the admitted repository identity; a moved mirror cannot supply its provider.
        meta.put("repository_id", metadata.repositoryId());
        if (work.repository().id() == metadata.repositoryId())
            meta.put("provider_id", work.repository().providerId());
        meta.put("author", author != null ? author.getLogin() : null);
        meta.put("author_id", author != null ? author.getNativeId() : null);
        meta.put("issue_type", issue.type());
        meta.put("is_locked", issue.locked());
        meta.put("sub_issues_total", children != null ? children.total() : null);
        meta.put("sub_issues_completed", children != null ? children.completed() : null);
        if (children != null) meta.put("sub_issues_source", children.source());
        meta.put("milestone", work.milestone());
        meta.put("closed_at", work.closedAt() != null ? work.closedAt().toString() : null);
        ArrayNode labels = meta.putArray("labels");
        work.labels().stream().sorted().forEach(labels::add);
        ArrayNode assignees = meta.putArray("assignees");
        work.assignees().stream()
                .map(User::getLogin)
                .filter(Objects::nonNull)
                .sorted()
                .forEach(assignees::add);
        return meta;
    }
}
