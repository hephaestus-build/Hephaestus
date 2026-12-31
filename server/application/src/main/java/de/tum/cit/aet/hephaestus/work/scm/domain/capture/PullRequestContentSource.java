package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureContext.OUTPUT_PREFIX;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.context.WorkspaceScmProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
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
@Order(100)
public class PullRequestContentSource {

    private static final int MAX_COMMIT_RECORD_BYTES = 4 * 1024 * 1024;

    public static final SourceKind CORE = new SourceKind("scm.pull-request.core");
    public static final SourceKind CHECKS = PullRequestChecksRecord.KIND;
    public static final String CHECKS_FILE = OUTPUT_PREFIX + PullRequestChecksRecord.FILE_NAME;
    public static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");
    public static final SourceKind COMMENTS = new SourceKind("scm.pull-request.comments");
    public static final String RETAINED_BODY_UNKNOWN = "RETAINED_BODY_UNKNOWN";

    public Set<SourceKind> sourceKinds() {
        return Set.of(CORE, CHECKS, DIFF, COMMENTS);
    }

    /** Pins {@code base_sha} and {@code head_sha} for derived change views and diff citations. */
    public static final String CHANGE_FILE = OUTPUT_PREFIX + "change.json";

    /**
     * Unescaped author text for line-based citations; metadata.json also contains it as a JSON
     * string.
     */
    public static final String DESCRIPTION_FILE = OUTPUT_PREFIX + "description.md";

    /**
     * Commit messages and file changes, in no promised order. Staged on the server so admission can
     * verify citations of commit messages.
     */
    public static final String COMMITS_FILE = OUTPUT_PREFIX + "commits.json";

    /**
     * What names people, such as {@code Co-authored-by: Name <address>}, with the lines that continue it: Git reads an
     * indented line as a part of the trailer before it. A squashed commit has such lines in the middle of its message too.
     */
    private static final Pattern TRAILER =
            Pattern.compile("(?im)^(?<key>[ \\t]*(?:[a-z0-9-]+-by|cc)[ \\t]*:)(?<people>.*(?:\\R[ \\t]+\\S.*)*+)");

    /**
     * A word that is an address: its domain ends in letters. A package with its version, a handle and a link are none.
     */
    private static final String ADDRESS_WORD = "(?<![^\\s<>,;()\\[\\]\"])(?![^\\s<>,;()\\[\\]\"]*://)"
            + "[^\\s<>@,;()\\[\\]\"]++@[^\\s<>@,;:()\\[\\]\"/]++"
            + "(?<=\\.(?:\\p{L}{2,63}|xn--[a-zA-Z0-9-]{1,59})\\.?)(?![@:/]\\S)";

    private static final Pattern ADDRESS =
            Pattern.compile(" ?+(?:<(?![^<>]*://)(?=[^<>\\r\\n]*+>)[^<>\\r\\n]*[^<>\\s]@[^<>\\r\\n]*+>|\\("
                    + ADDRESS_WORD + "\\)|" + ADDRESS_WORD + ")");

    private static final Pattern NAME_THAT_IS_AN_ADDRESS = Pattern.compile("<?(?:\"[^\"]*+\"|[^\\s@]++)@[^\\s@]++");

    public SourceKind sourceKindFor(String path) {
        var recordSource = ScmCitableTexts.recordSource(path);
        if (recordSource != null && sourceKinds().contains(recordSource)) return recordSource;
        if (path.equals(CHECKS_FILE)) return CHECKS;
        if (path.endsWith("comments.json")) return COMMENTS;
        if (path.equals(CHANGE_FILE) || path.startsWith("context/citable/")) return DIFF;
        return CORE;
    }

    private final ObjectMapper objectMapper;
    private final DeliveredPullRequestCommentLookup deliveredCommentLookup;
    private final GitRepositoryManager gitRepositoryManager;
    private final StoredWorkReader stored;
    private final ReviewRepositoryPreparer repositoryPreparer;

    public PullRequestContentSource(
            ObjectMapper objectMapper,
            GitRepositoryManager gitRepositoryManager,
            StoredWorkReader stored,
            ReviewRepositoryPreparer repositoryPreparer,
            DeliveredPullRequestCommentLookup deliveredCommentLookup) {
        this.objectMapper = objectMapper;
        this.gitRepositoryManager = gitRepositoryManager;
        this.stored = stored;
        this.repositoryPreparer = repositoryPreparer;
        this.deliveredCommentLookup = deliveredCommentLookup;
    }

    public CaptureContribution capture(ScmCaptureContext request, Set<SourceKind> selectedKinds) {
        if (!request.pullRequest()) {
            throw new IllegalStateException("PullRequestContentSource.capture called with unsupported variant: "
                    + request.getClass().getSimpleName());
        }
        ScmCaptureContext capture = request;
        ScmCapturedWork metadata = capture.work();
        long repositoryId = metadata.repositoryId();
        long changeId = metadata.sourceId();
        StoredChange change = stored.change(changeId).orElse(null);
        if (change == null || change.work().deletedAt() != null) {
            return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.NOT_FOUND);
        }
        ReviewRepositoryPreparer.PreparedReview prepared = null;
        var occasion = capture.occasion();
        // A review submitted on an older commit attests no diff of the occasion's pair: its words stay without code.
        boolean pairAttested = occasion == null || occasion.pairAttested();
        boolean cloneRequested =
                pairAttested && readsClone(selectedKinds, request.request().permittedSources());
        boolean cloneEnabled = cloneRequested && gitRepositoryManager.isEnabled();
        if (cloneEnabled) {
            prepared = request.preparation().prepare(repositoryPreparer, capture);
        } else {
            repositoryPreparer.authorize(capture);
        }
        Map<String, byte[]> files = new HashMap<>();
        Map<SourceKind, SourceCompleteness> completeness = new HashMap<>();
        Map<SourceKind, String> identities = new HashMap<>();
        Map<SourceKind, SourceContentState> contentStates = new HashMap<>();
        Map<SourceKind, List<String>> limitations = new HashMap<>();
        List<CitableText> citable = new ArrayList<>();

        Map<SourceKind, SourceCaptureState> states = selectedKinds.contains(DIFF) && !cloneEnabled
                ? Map.of(DIFF, new SourceCaptureState.NotCollected(SourceAbsenceReason.DISABLED))
                : Map.of();
        var unavailable = request.preparation().unavailableReason();
        if (selectedKinds.contains(DIFF) && unavailable != null)
            states = Map.of(DIFF, new SourceCaptureState.Unavailable(unavailable));
        if (selectedKinds.contains(DIFF) && !pairAttested)
            states = Map.of(DIFF, new SourceCaptureState.Unavailable(SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE));
        if (prepared != null) {
            ensureRepositoryAvailable(new RepositoryKey(capture.workspaceId(), repositoryId));
        }
        if (selectedKinds.contains(CORE) || selectedKinds.contains(CHECKS)) {
            ObjectNode observed =
                    occasion != null ? occasion.record() : workRecord(change, metadata, capture.capturedAt());
            if (selectedKinds.contains(CHECKS)) {
                ObjectNode checks = PullRequestChecksRecord.retained(observed);
                files.put(
                        CHECKS_FILE,
                        objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(checks));
                boolean complete =
                        checks.path("head_check_runs").path("complete").asBoolean(false);
                completeness.put(CHECKS, complete ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
                contentStates.put(
                        CHECKS,
                        complete && checks.path("head_check_runs").path("runs").isEmpty()
                                ? SourceContentState.EMPTY
                                : SourceContentState.NON_EMPTY);
                if (!complete)
                    limitations.put(
                            CHECKS,
                            List.of(
                                    checks.has("head_check_runs")
                                            ? "CHECK_RUNS_INCOMPLETE"
                                            : "CHECK_RUNS_NOT_OBSERVED"));
            }
            if (selectedKinds.contains(CORE)) {
                if (metadata.base() != null && metadata.head() != null)
                    identities.put(CORE, metadata.base() + ":" + metadata.head());
                ObjectNode staged = PullRequestChecksRecord.core(observed);
                boolean wordsLeftOut =
                        capture.leftOut(change.work().author()) || (occasion != null && occasion.authorLeftOut());
                if (wordsLeftOut) leaveOutAuthorWords(staged);
                storeMetadata(files, staged);
                // The words of the verified pinned version, read at capture. A body known to be absent
                // stages an empty description; a body the record does not carry as text stays unknown,
                // so no description is staged.
                JsonNode body = staged.get("body");
                if (body != null) {
                    files.put(
                            DESCRIPTION_FILE, (body.isNull() ? "" : body.asString()).getBytes(StandardCharsets.UTF_8));
                }
                List<String> unknown = new ArrayList<>();
                if (!staged.has("title")) unknown.add("RETAINED_TITLE_UNKNOWN");
                if (body == null) unknown.add(RETAINED_BODY_UNKNOWN);
                if (wordsLeftOut) unknown.add(LeftOutWords.LIMITATION);
                completeness.put(CORE, unknown.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
                if (!unknown.isEmpty()) limitations.put(CORE, unknown);
                // No observedAt: the record mixes words read at capture with status as last synced,
                // and the sync time would date the words to a moment they were not read.
                // metadata.json dates each part.
            }
        }
        if (selectedKinds.contains(COMMENTS)) {
            CommentCapture comments = loadComments(capture.workspaceId(), changeId);
            storeComments(files, comments, capture);
            var limitation = stored.discussion(changeId)
                    .map(StoredDiscussion::limitation)
                    .orElse(null);
            List<String> missing = new ArrayList<>();
            if (limitation != null) missing.add(limitation);
            if (comments.comments().stream().anyMatch(comment -> capture.leftOut(comment.author())))
                missing.add(LeftOutWords.LIMITATION);
            completeness.put(COMMENTS, missing.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
            if (!missing.isEmpty()) limitations.put(COMMENTS, missing);
            contentStates.put(
                    COMMENTS, comments.comments().isEmpty() ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY);
        }
        if (prepared != null) {
            // Commit words stay personal CORE records; the authorized DIFF plan supplies their pinned range.
            if (selectedKinds.contains(CORE)) storeCommits(files, prepared, capture);
            String version = Objects.requireNonNull(metadata.base()) + ":" + prepared.head();
            if (selectedKinds.contains(DIFF)) {
                var changedPaths = gitRepositoryManager.changedPaths(prepared.key(), prepared.base(), prepared.head());
                var texts = ScmCitableTexts.changed(gitRepositoryManager, prepared, files);
                citable.addAll(texts.texts());
                storeChange(files, prepared, request.preparation().diffVersion(), changedPaths, texts.leftOut());
                completeness.put(
                        DIFF, texts.leftOut().isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
                if (!texts.leftOut().isEmpty())
                    limitations.put(DIFF, List.of(ScmCitableTexts.CHANGED_FILE_NOT_CAPTURED));
                identities.put(DIFF, version);
                contentStates.put(
                        DIFF, changedPaths.isEmpty() ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY);
            }
        }
        return new CaptureContribution(
                files,
                completeness,
                identities,
                Map.of(),
                Map.of(),
                contentStates,
                states,
                Map.of(),
                null,
                limitations,
                List.of(),
                List.of(),
                Stream.concat(
                                citable.stream(),
                                ScmCitableTexts.files(files, this::sourceKindFor, objectMapper).stream()
                                        .filter(text -> !text.stagedPath().startsWith("context/citable/")))
                        .toList());
    }

    /** Whether a capture of these sources reads the clone: the diff, or the core record with its commits. */
    public static boolean readsClone(Set<SourceKind> selectedKinds, Set<SourceKind> permittedKinds) {
        return selectedKinds.contains(DIFF) || (selectedKinds.contains(CORE) && permittedKinds.contains(DIFF));
    }

    private void ensureRepositoryAvailable(RepositoryKey repositoryId) {
        if (!gitRepositoryManager.isRepositoryCloned(repositoryId)) {
            throw new ItemCaptureException(
                    ItemCaptureCode.CAPTURE_FAILED,
                    "Repository is not available locally for evidence capture: repoId=" + repositoryId);
        }
    }

    private void storeMetadata(Map<String, byte[]> files, JsonNode content) {
        try {
            files.put(
                    OUTPUT_PREFIX + "metadata.json",
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(content));
        } catch (JacksonException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "Failed to serialize pull request metadata", e);
        }
    }

    private void storeChange(
            Map<String, byte[]> files,
            ReviewRepositoryPreparer.PreparedReview prepared,
            @Nullable ScmDiffVersion version,
            Set<String> changedPaths,
            Set<String> leftOut) {
        ObjectNode change = objectMapper.createObjectNode();
        change.put("base_sha", prepared.base());
        change.put("head_sha", prepared.head());
        if (version != null) {
            if (!version.base().equals(prepared.base()) || !version.head().equals(prepared.head()))
                throw new ItemCaptureException(
                        ItemCaptureCode.VERSION_UNAVAILABLE, "Diff version differs from the reviewed range");
            change.put("start_sha", version.start());
            change.put("diff_version_id", version.id());
        }
        change.set(
                "changed_paths",
                objectMapper.valueToTree(changedPaths.stream().sorted().toList()));
        change.put("diff", gitRepositoryManager.unifiedDiff(prepared.key(), prepared.base(), prepared.head()));
        change.set(
                "left_out", objectMapper.valueToTree(leftOut.stream().sorted().toList()));
        try {
            files.put(CHANGE_FILE, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(change));
        } catch (JacksonException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "Failed to serialize the reviewed change", e);
        }
    }

    /** Hands each commit of {@code range} to {@code consumer} as {@link #COMMITS_FILE} holds it, in no promised order. */
    public void readCommits(
            ReviewRepositoryPreparer.PreparedReview range, ScmCapturedWork work, Consumer<ObjectNode> consumer) {
        gitRepositoryManager.forEachCommitBetween(
                range.key(), range.base(), range.head(), commit -> consumer.accept(commitRecord(commit, work)));
    }

    private void storeCommits(
            Map<String, byte[]> files, ReviewRepositoryPreparer.PreparedReview prepared, ScmCaptureContext capture) {
        var root = objectMapper.createObjectNode();
        var commits = root.putArray("commits");
        long[] bytes = {0};
        gitRepositoryManager.forEachCommitBetween(prepared.key(), prepared.base(), prepared.head(), commit -> {
            ObjectNode record = commitRecord(commit, capture.work());
            bytes[0] += objectMapper.writeValueAsBytes(record).length;
            if (bytes[0] > MAX_COMMIT_RECORD_BYTES)
                throw new ItemCaptureException(
                        ItemCaptureCode.SOURCE_TOO_LARGE, "Captured commit records exceed the size limit");
            commits.add(record);
        });
        byte[] captured = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
        if (captured.length > MAX_COMMIT_RECORD_BYTES)
            throw new ItemCaptureException(
                    ItemCaptureCode.SOURCE_TOO_LARGE, "Captured commit records exceed the size limit");
        files.put(COMMITS_FILE, captured);
    }

    private ObjectNode commitRecord(CommitDetails commit, ScmCapturedWork work) {
        var record = objectMapper.createObjectNode();
        record.put("sha", commit.sha());
        var message = withoutTrailerAddresses(commit.rawMessage());
        record.put("message", message);
        var references = new IssueReferences(work);
        references.collect("message", message);
        references.recordOccurrences(record);
        putName(record, "author", commit.authorName());
        record.put("authoredAt", commit.authoredAt().toString());
        putName(record, "committer", commit.committerName());
        record.put("committedAt", commit.committedAt().toString());
        var parents = record.putArray("parents");
        commit.parentShas().forEach(parents::add);
        var files = record.putArray("files");
        for (var change : commit.fileChanges()) {
            var file = files.addObject();
            file.put("path", change.filename());
            file.put(
                    "status",
                    switch (change.changeType()) {
                        case ADDED -> "A";
                        case MODIFIED -> "M";
                        case REMOVED -> "D";
                        case RENAMED -> "R";
                        case COPIED -> "C";
                        case CHANGED -> "T";
                        case UNKNOWN -> "U";
                    });
            if (change.previousFilename() != null) file.put("oldPath", change.previousFilename());
            file.put("additions", change.additions());
            file.put("deletions", change.deletions());
        }
        return record;
    }

    /** Git lets a person use an address as their name. The record then has no name for them. */
    private static void putName(ObjectNode record, String field, String name) {
        if (!NAME_THAT_IS_AN_ADDRESS.matcher(name.strip()).matches()) record.put(field, name);
    }

    static String withoutTrailerAddresses(String message) {
        return TRAILER.matcher(message)
                .replaceAll(trailer -> Matcher.quoteReplacement(trailer.group("key")
                        + ADDRESS.matcher(trailer.group("people")).replaceAll("")));
    }

    /**
     * The title and body of an author who refuses and is no subject of this review, and their name. An empty body holds
     * no words to leave out, so it stays: a marker there would say that a description exists.
     */
    private static void leaveOutAuthorWords(ObjectNode record) {
        record.remove(List.of("author", "author_id", "author_bot"));
        if (record.has("title")) record.put("title", LeftOutWords.MARKER);
        if (!record.path("body").asString("").isBlank()) record.put("body", LeftOutWords.MARKER);
    }

    private void storeComments(Map<String, byte[]> files, CommentCapture comments, ScmCaptureContext capture) {
        JsonNode serialized = buildReviewComments(comments, capture::leftOut);
        try {
            files.put(
                    OUTPUT_PREFIX + "comments.json",
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(serialized));
        } catch (JacksonException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "Failed to serialize review comments", e);
        }
    }

    /**
     * The pull request's work record, {@code context/metadata.json}, as the practice runner reads
     * it ({@code WORK_RECORDS["scm.pull_request"]} in {@code lib/contract.ts}): the mirror as read
     * at capture, after the capture verified it against the pinned version.
     */
    public static ObjectNode workRecord(StoredChange change, ScmCapturedWork work, @Nullable Instant capturedAt) {
        var stored = change.work();
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        // Which time each part describes. Every field is read at capture: that time is neither the
        // provider event time nor the admission time, and it recovers no earlier snapshot. The
        // mirror sync time dates the status fields only.
        ObjectNode basis = result.putObject("basis");
        basis.put("other_fields", "CAPTURE");
        putInstant(basis, "captured_at", capturedAt);
        putInstant(basis, "mirror_synced_at", stored.syncedAt());
        result.put("pr_number", work.number());
        result.put("pr_url", work.url());
        result.put("repository_full_name", work.repositoryPath());
        // Preserve the pinned repository identity; the mirror supplies its provider only while it
        // still matches.
        result.put("repository_id", work.repositoryId());
        if (stored.repository().id() == work.repositoryId())
            result.put("provider_id", stored.repository().providerId());
        result.put("source_branch", work.sourceBranch());
        result.put("target_branch", work.targetBranch());
        String reviewedHead = Objects.requireNonNull(work.head(), "Pinned pull request has no head");
        result.put("commit_sha", reviewedHead);
        result.put("subject_role", work.reviewSourceId() == null ? "AUTHOR" : "REVIEWER");

        // Equal to the pinned version's words: the capture refuses a version whose title or body changed.
        result.put("title", work.title());
        result.put("body", work.body());
        if (stored.state() != null) result.put("state", stored.state().name());
        result.put("is_draft", change.draft());
        // Stated on its own because state alone does not carry it: a pull request the webhook
        // closed after the merge is stored CLOSED with merged_at set, and is merged.
        result.put("is_merged", change.merged());
        putInstant(result, "created_at", stored.createdAt());
        putInstant(result, "closed_at", stored.closedAt());
        putInstant(result, "merged_at", change.mergedAt());
        var counts = change.counts();
        if (counts != null) {
            result.put("additions", counts.additions());
            result.put("deletions", counts.deletions());
            result.put("changed_files", counts.changedFiles());
        }
        var author = stored.author();
        if (author != null) {
            result.put("author", author.getLogin());
            result.put("author_id", author.getNativeId());
            if (author.getType() == User.Type.BOT) result.put("author_bot", true);
        }
        if (change.mergedBy() != null) result.put("merged_by", change.mergedBy().getLogin());
        ArrayNode labels = result.putArray("labels");
        stored.labels().stream().sorted().forEach(labels::add);
        ArrayNode assignees = result.putArray("assignees");
        stored.assignees().stream().map(User::getLogin).sorted().forEach(assignees::add);
        if (stored.milestone() != null) result.put("milestone", stored.milestone());
        result.setAll(checks(change, reviewedHead));
        if (change.reviewDecision() != null) result.put("review_decision", change.reviewDecision());

        return result;
    }

    /** The checks of the reviewed head: nothing is known about them when the change has another head now. */
    private static ObjectNode checks(StoredChange change, String reviewedHead) {
        return change.checks() != null && reviewedHead.equals(change.head())
                ? change.checks()
                : JsonNodeFactory.instance.objectNode().put("commit_sha", reviewedHead);
    }

    /**
     * The work record of an occasion, as {@link #workRecord} reads it in the transaction that records the occasion.
     * Its basis says so: every field describes the work when the occasion was observed, which is when Hephaestus stored
     * it, not a provider time. The mirror sync time dates the status fields only.
     */
    public static ObjectNode occasionRecord(StoredChange change, ScmCapturedWork work, Instant observedAt) {
        ObjectNode result = workRecord(change, work, null);
        ObjectNode basis = (ObjectNode) result.get("basis");
        basis.put("other_fields", "OCCASION");
        putInstant(basis, "observed_at", observedAt);
        return result;
    }

    private static void putInstant(ObjectNode node, String field, @Nullable Instant instant) {
        if (instant != null) node.put(field, instant.toString());
    }

    private CommentCapture loadComments(long workspaceId, long changeId) {
        var posted = deliveredCommentLookup.findForPullRequest(workspaceId, changeId, ScmItemEvents.PULL_REQUEST);
        return loadComments(changeId, Integer.MAX_VALUE, posted);
    }

    private CommentCapture loadComments(long changeId, int limit, DeliveredPullRequestCommentLookup.CommentIds posted) {
        var comments = new ArrayList<>(stored.lineComments(changeId, limit));
        comments.removeIf(comment ->
                ReviewCommand.matches(comment.body()) || posted.inline().contains(comment.nativeId()));
        comments.sort(
                Comparator.comparing(StoredLineComment::createdAt, Comparator.nullsLast(Comparator.naturalOrder())));
        return new CommentCapture(comments, posted);
    }

    /** The same record used for the source fingerprint, after the reader bounds and authorizes this discussion. */
    public JsonNode commentsForRead(long changeId, Predicate<@Nullable User> leftOut) {
        // Looking up delivery receipts would also load unrelated discussions. If capture excluded a
        // delivered comment, this record differs and the reader rejects its fingerprint.
        var posted = new DeliveredPullRequestCommentLookup.CommentIds(Set.of(), Set.of(), Set.of());
        return buildReviewComments(loadComments(changeId, 48, posted), leftOut);
    }

    private JsonNode buildReviewComments(CommentCapture comments, Predicate<@Nullable User> leftOut) {
        var commentsArray = objectMapper.createArrayNode();
        for (var comment : comments.comments()) {
            var commentNode = objectMapper.createObjectNode();
            var author = comment.author();
            if (leftOut.test(author)) {
                // The marker keeps its place in the order, with nothing that leads to its author.
                commentsArray.add(commentNode.put("body", LeftOutWords.MARKER));
                continue;
            }
            // Thread and parent-comment IDs link these entries to review_threads.json and
            // comments.json.
            commentNode.put("id", comment.id());
            if (comment.thread() != null)
                commentNode.put("thread", comment.thread().id());
            var parent = comment.parent();
            if (parent != null && !ReviewCommand.matches(parent.body())) {
                commentNode.put("in_reply_to", parent.id());
                String omitted =
                        leftOut.test(parent.author()) ? LeftOutWords.LIMITATION : comments.omittedParentReason(parent);
                if (omitted != null) commentNode.put("in_reply_to_omitted_reason", omitted);
            }
            commentNode.put("path", comment.path());
            // A comment on the file has no line. An absent key says so, a line 0 would be an anchor.
            if (comment.line() != null) commentNode.put("line", comment.line());
            // LEFT is a line of the base, RIGHT a line of the head.
            if (comment.side() != null) commentNode.put("side", comment.side().name());
            if (Boolean.TRUE.equals(comment.outdated())) commentNode.put("outdated", true);
            commentNode.put("native_id", comment.nativeId());
            if (comment.commit() != null) commentNode.put("commit_id", comment.commit());
            String body = comment.body();
            if (body != null && !body.isBlank()) CapturedReferences.include(Kind.INLINE_COMMENT, comment.nativeId());
            commentNode.put("body", body);
            if (body != null && body.contains(WorkspaceScmProjection.HEPHAESTUS_MARKER))
                commentNode.put("quotesHephaestusMarker", true);
            putInstant(commentNode, "created_at", comment.createdAt());
            putInstant(commentNode, "updated_at", comment.updatedAt());
            if (author != null) {
                commentNode.put("author", author.getLogin());
                commentNode.put("author_id", author.getNativeId());
                if (author.getType() == User.Type.BOT) commentNode.put("bot", true);
            }
            commentsArray.add(commentNode);
        }
        return commentsArray;
    }

    private record CommentCapture(
            List<StoredLineComment> comments, DeliveredPullRequestCommentLookup.CommentIds posted) {
        @Nullable
        String omittedParentReason(StoredLineComment.Parent parent) {
            long id = parent.nativeId();
            if (posted.inlineFeedback().contains(id)) return "DELIVERED_FEEDBACK";
            return posted.inline().contains(id) ? "FEEDBACK_MARKER" : null;
        }
    }
}
