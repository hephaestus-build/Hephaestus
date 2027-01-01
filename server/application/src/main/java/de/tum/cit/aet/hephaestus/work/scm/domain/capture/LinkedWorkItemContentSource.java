package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.git.CommitMessages;
import static de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureContext.OUTPUT_PREFIX;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

// Textual issue references are candidates for the review to interpret.
@Component
@ConditionalOnServerRole
@Order(200)
public class LinkedWorkItemContentSource {

    /** Number references cannot prove that all linked work was found, so this source always states it. */
    public static final String NOT_PROVEN_COMPLETE = SourceCaptureState.Available.LINKED_WORK_NOT_PROVEN_COMPLETE;

    public static final SourceKind KIND = new SourceKind("scm.linked-work-items");

    public Set<SourceKind> sourceKinds() {
        return Set.of(KIND);
    }

    public SourceKind sourceKindFor(String path) {
        var recordSource = ScmCitableTexts.recordSource(path);
        if (recordSource != null && sourceKinds().contains(recordSource)) return recordSource;
        return KIND;
    }

    private static final Logger log = LoggerFactory.getLogger(LinkedWorkItemContentSource.class);

    static final String OUTPUT_FILE = OUTPUT_PREFIX + "linked_work_items.json";

    /**
     * Title and unescaped body for line-based citations; the JSON projection escapes the same text.
     */
    static final String ITEMS_PREFIX = OUTPUT_PREFIX + "linked_work_items/";

    private static final String BODY_PROVENANCE =
            "The body below is the issue's text as mirrored when this was captured; these dates are the issue's, not"
                    + " when any line of it was written.";

    private final ObjectMapper objectMapper;
    private final StoredWorkReader stored;
    private final GitRepositoryManager gitRepositoryManager;
    private final ReviewRepositoryPreparer repositoryPreparer;
    private final ScmCaptureConsent consent;

    public LinkedWorkItemContentSource(
            ObjectMapper objectMapper,
            StoredWorkReader stored,
            GitRepositoryManager gitRepositoryManager,
            ReviewRepositoryPreparer repositoryPreparer,
            ScmCaptureConsent consent) {
        this.objectMapper = objectMapper;
        this.stored = stored;
        this.gitRepositoryManager = gitRepositoryManager;
        this.repositoryPreparer = repositoryPreparer;
        this.consent = consent;
    }

    /** Whether a capture of these sources reads the clone, for the references in the commit messages. */
    public static boolean readsClone(Set<SourceKind> selectedKinds) {
        return selectedKinds.contains(KIND);
    }

    public CaptureContribution capture(ScmCaptureContext request, Set<SourceKind> selectedKinds) {
        if (!readsClone(selectedKinds) || !request.pullRequest()) {
            return CaptureContribution.empty();
        }
        try {
            ScmCaptureContext capture = request;
            ReviewRepositoryPreparer.PreparedReview prepared = null;
            if (gitRepositoryManager.isEnabled()) {
                prepared = request.preparation().prepare(repositoryPreparer, capture);
                // Without the commits, the references in their messages are unread: an answer from the title alone
                // is not the linked work, and a later read with the commits would find unchanged work changed.
                var unavailable = request.preparation().unavailableReason();
                if (unavailable != null) return CaptureContribution.unavailable(Set.of(KIND), unavailable);
            } else {
                repositoryPreparer.authorize(capture);
            }
            ScmCapturedWork m = capture.work();
            long repositoryId = m.repositoryId();
            StoredChange change = stored.change(m.sourceId()).orElse(null);

            // The provider's closing candidates before what the text mentions: a link made in the
            // provider's UI matches no `#N`. A review names a candidate by its bare number, which only an issue of this
            // repository can own.
            Map<IssueKey, StoredIssue> closing = new LinkedHashMap<>();
            if (change != null) {
                long own = change.work().repository().id();
                for (var issue : stored.closedBy(capture.pinned().item()))
                    if (issue.work().repository().id() == own) closing.put(key(issue), issue);
            }
            // An event review reads references from the words its occasion retained. The linked issues themselves are
            // read now, so they are used only while their material is still the one the occasion recorded.
            var occasion = capture.occasion();
            String title = occasion != null
                    ? m.title()
                    : change == null ? null : change.work().title();
            String body = occasion != null
                    ? m.body()
                    : change == null ? null : change.work().body();
            if (occasion != null
                    && !Objects.equals(
                            occasion.linkedContextVersion(),
                            currentClosingMaterialVersion(
                                            repositoryId, m.head(), title, body, List.copyOf(closing.values()))
                                    .map(ItemVersion::value)
                                    .orElse(null)))
                return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE);
            var references = new IssueReferences(capture.work());
            boolean authorLeftOut =
                    (change != null && capture.leftOut(change.work().author()))
                            || (occasion != null && occasion.authorLeftOut());
            if (!authorLeftOut) {
                references.collect("title", title);
                references.collect("body", body);
            }
            references.branch(firstNonBlank(m.sourceBranch(), change == null ? null : change.sourceBranch()));
            // A review on an older commit attests none of the commits up to the occasion's head.
            if (prepared != null && (occasion == null || occasion.pairAttested())) {
                // Resolve candidates here, but keep the occurrences only with the permitted commit record.
                collectMessages(references, prepared);
            }

            ArrayNode items = objectMapper.createArrayNode();
            List<Integer> unresolved = new ArrayList<>();
            Map<String, byte[]> files = new LinkedHashMap<>();
            Map<IssueKey, StoredIssue> linked = new LinkedHashMap<>(closing);
            var named = references.numbers().stream()
                    .filter(number -> !closing.containsKey(new IssueKey(repositoryId, number)))
                    .toList();
            Map<Integer, StoredIssue> found = stored.issues(repositoryId, named).stream()
                    .collect(Collectors.toMap(issue -> issue.work().number(), Function.identity()));
            for (int number : named) {
                var resolved = found.get(number);
                if (resolved == null) {
                    // Found, and pointing at an issue this repository does not mirror: another
                    // repository or an external tracker.
                    unresolved.add(number);
                    continue;
                }
                linked.put(new IssueKey(repositoryId, number), resolved);
            }
            var contributor = consent.contributorsFor(linked.values().stream()
                    .map(issue -> issue.work().author())
                    .filter(Objects::nonNull)
                    .toList());
            boolean wordsLeftOut = false;
            for (var entry : linked.entrySet()) {
                var issue = entry.getValue();
                if (CapturedReferences.recording()) {
                    CapturedReferences.include(Kind.LINKED_ISSUE, issue.work().id());
                    CapturedReferences.repository(issue.work().repository().id());
                }
                // A linked issue's author is no subject of this review: their refusal leaves out its text only.
                var author = issue.work().author();
                boolean leftOut = author != null && !consent.admits(contributor.apply(author));
                wordsLeftOut |= leftOut;
                String path = path(entry.getKey(), repositoryId);
                var item = toItem(issue, closing.containsKey(entry.getKey()) ? "closesOnMerge" : "mentions", leftOut);
                item.put("path", path);
                item.put("local", entry.getKey().repositoryId() == repositoryId);
                items.add(item);
                files.put(path, leftOut ? LeftOutWords.MARKER.getBytes(StandardCharsets.UTF_8) : asText(issue));
            }

            ObjectNode root = objectMapper.createObjectNode();
            root.set("workItems", items);
            ArrayNode unresolvedRefs = root.putArray("unresolvedReferences");
            unresolved.forEach(unresolvedRefs::add);
            root.put("truncated", false);
            references.recordOccurrences(root);
            boolean otherRepositories = references.recordOtherRepositories(root);

            files.put(OUTPUT_FILE, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root));
            List<String> missing = new ArrayList<>(List.of(NOT_PROVEN_COMPLETE));
            if (wordsLeftOut) missing.add(LeftOutWords.LIMITATION);
            log.debug("Linked work items: wrote {} item(s), unresolved={}", items.size(), unresolved.size());
            var content =
                    items.isEmpty() && !otherRepositories ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY;
            return new CaptureContribution(
                    files,
                    Map.of(KIND, SourceCompleteness.PARTIAL),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(KIND, content),
                    Map.of(),
                    Map.of(),
                    null,
                    Map.of(KIND, missing),
                    List.of(),
                    List.of(),
                    ScmCitableTexts.files(files, this::sourceKindFor, objectMapper));
        } catch (JacksonException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "Linked-work-item collection failed", e);
        } catch (GitRepositoryManager.GitOperationException e) {
            throw new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "Linked-work-item collection failed", e);
        }
    }

    /** The issues that {@code work} names, and with {@code range} also those that only its commit messages name. */
    public IssueMentions mentions(ScmCapturedWork work, ReviewRepositoryPreparer.@Nullable PreparedReview range) {
        var references = new IssueReferences(work);
        references.collect("title", work.title());
        references.collect("body", work.body());
        references.branch(work.sourceBranch());
        if (range != null) collectMessages(references, range);
        return references.mentions(range != null);
    }

    private void collectMessages(IssueReferences references, ReviewRepositoryPreparer.PreparedReview range) {
        gitRepositoryManager.forEachCommitSignature(
                range.key(),
                range.base(),
                range.head(),
                commit -> references.collect(null, CommitMessages.withoutTrailerAddresses(commit.message())));
    }

    /** The same context from a change and the issues that it closes, as stored now. */
    public static Optional<ItemVersion> currentClosingMaterialVersion(
            StoredChange change, List<StoredIssue> closingIssues) {
        return currentClosingMaterialVersion(
                change.work().repository().id(),
                change.head(),
                change.work().title(),
                change.work().body(),
                closingIssues);
    }

    /** The same context from a pull request's stored head, title and description, without its entity. */
    public static Optional<ItemVersion> currentClosingMaterialVersion(
            long repositoryId,
            @Nullable String head,
            @Nullable String title,
            @Nullable String body,
            List<StoredIssue> closingIssues) {
        if (closingIssues.isEmpty()
                || closingIssues.stream().anyMatch(issue -> issue.work().deletedAt() != null)) {
            return Optional.empty();
        }
        List<@Nullable String> parts = new ArrayList<>();
        parts.add(head);
        parts.add(title);
        parts.add(body);
        closingIssues.stream()
                .sorted(Comparator.comparingLong(
                                (StoredIssue issue) -> key(issue).repositoryId())
                        .thenComparingInt(issue -> key(issue).number()))
                .forEach(issue -> {
                    var linked = key(issue);
                    parts.add(
                            linked.repositoryId() == repositoryId
                                    ? Integer.toString(linked.number())
                                    : linked.repositoryId() + "#" + linked.number());
                    parts.add(text(issue));
                });
        return Optional.of(ScmVersion.ofContentDigest(parts.toArray(String[]::new)));
    }

    private record IssueKey(long repositoryId, int number) {}

    private static IssueKey key(StoredIssue issue) {
        return new IssueKey(issue.work().repository().id(), issue.work().number());
    }

    private static String path(IssueKey issue, long repositoryId) {
        String prefix = issue.repositoryId() == repositoryId ? "" : issue.repositoryId() + "-";
        return ITEMS_PREFIX + prefix + issue.number() + ".md";
    }

    public static byte[] asText(StoredIssue issue) {
        return text(issue).getBytes(StandardCharsets.UTF_8);
    }

    public static Optional<Boolean> capturedClosingMaterialMatches(
            List<SourceCapture> sources, long repositoryId, List<StoredIssue> closingIssues) {
        var capture = sources.stream()
                .filter(source -> KIND.equals(source.kind()) && source.state() instanceof SourceCaptureState.Available)
                .findFirst()
                .orElse(null);
        if (capture == null
                || closingIssues.isEmpty()
                || closingIssues.stream().anyMatch(issue -> issue.work().deletedAt() != null)) return Optional.empty();
        for (var issue : closingIssues) {
            String path = path(key(issue), repositoryId);
            var file = capture.files().stream()
                    .filter(candidate -> path.equals(candidate.path()))
                    .findFirst()
                    .orElse(null);
            if (file == null) return Optional.empty();
            if (!file.sha256().equals(ScmVersion.contentHash(asText(issue)))) return Optional.of(false);
        }
        return Optional.of(true);
    }

    private static String text(StoredIssue issue) {
        var work = issue.work();
        // Dates need quotable text so the review can cite when the issue opened or closed.
        String dates = "Opened "
                + (work.createdAt() == null ? "at an unknown time" : work.createdAt())
                + (work.closedAt() == null ? "" : ", closed " + work.closedAt())
                + (work.state() == null ? "" : ", state " + work.state().name())
                + ".";
        return "# " + work.title() + "\n\n" + dates + "\n" + BODY_PROVENANCE + "\n\n"
                + (work.body() == null ? "" : work.body());
    }

    private ObjectNode toItem(StoredIssue issue, String how, boolean leftOut) {
        var work = issue.work();
        ObjectNode node = objectMapper.createObjectNode();
        node.put("number", work.number());
        node.put("how", how);
        node.put("title", leftOut ? LeftOutWords.MARKER : work.title());
        if (work.state() != null) node.put("state", work.state().name());
        node.put("body", leftOut ? LeftOutWords.MARKER : work.body());
        // The address and the dates of a left-out item lead to its author.
        if (!leftOut) {
            node.put("url", work.url());
            if (work.createdAt() != null) node.put("createdAt", work.createdAt().toString());
            if (work.closedAt() != null) node.put("closedAt", work.closedAt().toString());
        }
        ArrayNode labels = node.putArray("labels");
        // A set has no order, and the source fingerprint reads the rendered order.
        work.labels().stream().sorted().forEach(labels::add);
        var children = issue.children();
        if (children != null) {
            node.put("subIssuesTotal", children.total());
            node.put("subIssuesCompleted", children.completed());
            node.put("subIssuesSource", children.source());
        }
        return node;
    }

    private static @Nullable String firstNonBlank(@Nullable String a, @Nullable String b) {
        if (a != null && !a.isBlank()) return a;
        return (b != null && !b.isBlank()) ? b : null;
    }
}
