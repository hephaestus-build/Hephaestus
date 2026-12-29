package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureContext.OUTPUT_PREFIX;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueProgress;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    private static final Pattern NUMBER_REF = Pattern.compile("(?<![\\w/.-])#(\\d+)(?![\\w]|\\.[0-9])");
    private static final Pattern BRANCH_REF = Pattern.compile("(?:^|/)(\\d{1,7})-");

    private final ObjectMapper objectMapper;
    private final PullRequestRepository pullRequestRepository;
    private final IssueRepository issueRepository;
    private final GitRepositoryManager gitRepositoryManager;
    private final ReviewRepositoryPreparer repositoryPreparer;
    private final ScmCaptureConsent consent;
    private final RepositoryMonitorQuery monitors;

    public LinkedWorkItemContentSource(
            ObjectMapper objectMapper,
            PullRequestRepository pullRequestRepository,
            IssueRepository issueRepository,
            GitRepositoryManager gitRepositoryManager,
            ReviewRepositoryPreparer repositoryPreparer,
            ScmCaptureConsent consent,
            RepositoryMonitorQuery monitors) {
        this.monitors = monitors;
        this.objectMapper = objectMapper;
        this.pullRequestRepository = pullRequestRepository;
        this.issueRepository = issueRepository;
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
            long pullRequestId = m.sourceId();
            PullRequest pullRequest =
                    pullRequestRepository.findById(pullRequestId).orElse(null);

            // The provider's closing candidates before what the text mentions: a link made in the
            // provider's UI matches no `#N`.
            Map<IssueKey, Issue> closing = new LinkedHashMap<>();
            if (pullRequest != null) {
                List<Issue> closingIssues = pullRequestRepository.findClosingIssuesById(pullRequest.getId());
                for (Issue issue : closingIssues) {
                    closing.put(key(issue), issue);
                }
            }
            // An event review reads references from the words its occasion retained. The linked issues themselves are
            // read now, so they are used only while their material is still the one the occasion recorded.
            var occasion = capture.occasion();
            String title = occasion != null ? m.title() : pullRequest == null ? null : pullRequest.getTitle();
            String body = occasion != null ? m.body() : pullRequest == null ? null : pullRequest.getBody();
            if (occasion != null
                    && !Objects.equals(
                            occasion.linkedContextVersion(),
                            currentClosingMaterialVersion(
                                            repositoryId, m.head(), title, body, List.copyOf(closing.values()))
                                    .map(ItemVersion::value)
                                    .orElse(null)))
                return CaptureContribution.unavailable(selectedKinds, SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE);
            Set<Integer> numbers = new LinkedHashSet<>();
            var references = new IssueReferences(capture);
            collect(NUMBER_REF, title, numbers);
            String visibleBody = body == null
                    ? null
                    : IssueReferences.HTML_COMMENT.matcher(body).replaceAll("");
            collect(NUMBER_REF, visibleBody, numbers);
            references.collect(title, numbers);
            references.collect(body, numbers);
            collect(
                    BRANCH_REF,
                    firstNonBlank(m.sourceBranch(), pullRequest == null ? null : pullRequest.getHeadRefName()),
                    numbers);
            // A review on an older commit attests none of the commits up to the occasion's head.
            if (prepared != null && (occasion == null || occasion.pairAttested())) {
                gitRepositoryManager.forEachCommitSignature(
                        prepared.key(), prepared.base(), prepared.head(), commit -> {
                            collect(NUMBER_REF, commit.message(), numbers);
                            references.collect(commit.message(), numbers);
                        });
            }

            ArrayNode items = objectMapper.createArrayNode();
            List<Integer> unresolved = new ArrayList<>();
            Map<String, byte[]> files = new LinkedHashMap<>();
            Map<IssueKey, Issue> linked = new LinkedHashMap<>(closing);
            for (int number : numbers) {
                var key = new IssueKey(repositoryId, number);
                if (linked.containsKey(key)) continue;
                var resolved = issueRepository.findByRepositoryIdAndNumber(repositoryId, number);
                if (resolved.isEmpty()) {
                    // Found, and pointing at an issue this repository does not mirror: another
                    // repository or an external tracker.
                    unresolved.add(number);
                    continue;
                }
                linked.put(key, resolved.get());
            }
            var contributor = consent.contributorsFor(linked.values().stream()
                    .map(Issue::getAuthor)
                    .filter(Objects::nonNull)
                    .toList());
            boolean wordsLeftOut = false;
            for (var entry : linked.entrySet()) {
                var issue = entry.getValue();
                if (CapturedReferences.recording()) {
                    CapturedReferences.include(Kind.LINKED_ISSUE, issue.getId());
                    CapturedReferences.repository(issue.requireRepository().getId());
                }
                // A linked issue's author is no subject of this review: their refusal leaves out its text only.
                boolean leftOut = issue.getAuthor() != null && !consent.admits(contributor.apply(issue.getAuthor()));
                wordsLeftOut |= leftOut;
                String path = path(entry.getKey(), repositoryId);
                var item = toItem(issue, closing.containsKey(entry.getKey()) ? "closesOnMerge" : "mentions", leftOut);
                item.put("path", path);
                items.add(item);
                files.put(path, leftOut ? LeftOutWords.MARKER.getBytes(StandardCharsets.UTF_8) : asText(issue));
            }

            ObjectNode root = objectMapper.createObjectNode();
            root.set("workItems", items);
            ArrayNode unresolvedRefs = root.putArray("unresolvedReferences");
            unresolved.forEach(unresolvedRefs::add);
            root.put("truncated", false);
            var unread = references.record(root, monitors, capture.workspaceId());

            files.put(OUTPUT_FILE, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root));
            List<String> missing = new ArrayList<>(List.of(NOT_PROVEN_COMPLETE));
            if (wordsLeftOut) missing.add(LeftOutWords.LIMITATION);
            log.debug("Linked work items: wrote {} item(s), unresolved={}", items.size(), unresolved.size());
            var content = items.isEmpty() && unread.isEmpty() ? SourceContentState.EMPTY : SourceContentState.NON_EMPTY;
            Map<SourceKind, SourceCaptureState> states = unread.isEmpty()
                    ? Map.of()
                    : Map.of(
                            KIND,
                            new SourceCaptureState.Available(
                                    content,
                                    SourceCompleteness.PARTIAL,
                                    new SourceCaptureFacts(capture.capturedAt(), null, null, null, unread),
                                    missing));
            return new CaptureContribution(
                    files,
                    Map.of(KIND, SourceCompleteness.PARTIAL),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(KIND, content),
                    states,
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

    /** The same context from the pull request's closing issues as it stores them now. */
    public static Optional<ItemVersion> currentClosingMaterialVersion(PullRequest pullRequest) {
        return currentClosingMaterialVersion(pullRequest, List.copyOf(pullRequest.getClosingIssues()));
    }

    public static Optional<ItemVersion> currentClosingMaterialVersion(
            PullRequest pullRequest, List<Issue> closingIssues) {
        return currentClosingMaterialVersion(
                pullRequest.requireRepository().getId(),
                pullRequest.getHeadRefOid(),
                pullRequest.getTitle(),
                pullRequest.getBody(),
                closingIssues);
    }

    /** The same context from a pull request's stored head, title and description, without its entity. */
    public static Optional<ItemVersion> currentClosingMaterialVersion(
            long repositoryId,
            @Nullable String head,
            @Nullable String title,
            @Nullable String body,
            List<Issue> closingIssues) {
        if (closingIssues.isEmpty() || closingIssues.stream().anyMatch(issue -> issue.getDeletedAt() != null)) {
            return Optional.empty();
        }
        List<@Nullable String> parts = new ArrayList<>();
        parts.add(head);
        parts.add(title);
        parts.add(body);
        closingIssues.stream()
                .sorted(Comparator.comparingLong((Issue issue) -> key(issue).repositoryId())
                        .thenComparingInt(Issue::getNumber))
                .forEach(issue -> {
                    long linkedRepository = key(issue).repositoryId();
                    parts.add(
                            linkedRepository == repositoryId
                                    ? Integer.toString(issue.getNumber())
                                    : linkedRepository + "#" + issue.getNumber());
                    parts.add(text(issue));
                });
        return Optional.of(ScmVersion.ofContentDigest(parts.toArray(String[]::new)));
    }

    private record IssueKey(long repositoryId, int number) {}

    private static IssueKey key(Issue issue) {
        return new IssueKey(issue.requireRepository().getId(), issue.getNumber());
    }

    private static String path(IssueKey issue, long repositoryId) {
        String prefix = issue.repositoryId() == repositoryId ? "" : issue.repositoryId() + "-";
        return ITEMS_PREFIX + prefix + issue.number() + ".md";
    }

    public static byte[] asText(Issue issue) {
        return text(issue).getBytes(StandardCharsets.UTF_8);
    }

    public static Optional<Boolean> capturedClosingMaterialMatches(
            List<SourceCapture> sources, long repositoryId, List<Issue> closingIssues) {
        var capture = sources.stream()
                .filter(source -> KIND.equals(source.kind()) && source.state() instanceof SourceCaptureState.Available)
                .findFirst()
                .orElse(null);
        if (capture == null
                || closingIssues.isEmpty()
                || closingIssues.stream().anyMatch(issue -> issue.getDeletedAt() != null)) return Optional.empty();
        for (Issue issue : closingIssues) {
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

    private static String text(Issue issue) {
        // Dates need quotable text so the review can cite when the issue opened or closed.
        String dates = "Opened "
                + (issue.getCreatedAt() == null ? "at an unknown time" : issue.getCreatedAt())
                + (issue.getClosedAt() == null ? "" : ", closed " + issue.getClosedAt())
                + (issue.getState() == null ? "" : ", state " + issue.getState().name())
                + ".";
        return "# " + issue.getTitle() + "\n\n" + dates + "\n" + BODY_PROVENANCE + "\n\n"
                + (issue.getBody() == null ? "" : issue.getBody());
    }

    private ObjectNode toItem(Issue issue, String how, boolean leftOut) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("number", issue.getNumber());
        node.put("how", how);
        node.put("title", leftOut ? LeftOutWords.MARKER : issue.getTitle());
        if (issue.getState() != null) node.put("state", issue.getState().name());
        node.put("body", leftOut ? LeftOutWords.MARKER : issue.getBody());
        // The address and the dates of a left-out item lead to its author.
        if (!leftOut) {
            node.put("url", issue.getHtmlUrl());
            if (issue.getCreatedAt() != null)
                node.put("createdAt", issue.getCreatedAt().toString());
            if (issue.getClosedAt() != null)
                node.put("closedAt", issue.getClosedAt().toString());
        }
        ArrayNode labels = node.putArray("labels");
        // A set has no order, and the source fingerprint reads the rendered order.
        issue.getLabels().stream().map(Label::getName).sorted().forEach(labels::add);
        IssueRepository.ChildRollup children =
                (issue.getSubIssuesTotal() == null || issue.getSubIssuesCompleted() == null) && issue.getId() != null
                        ? issueRepository.countChildrenByParentIssueId(issue.getId(), Issue.State.CLOSED)
                        : null;
        var progress = IssueProgress.of(issue, children);
        if (progress.source() != null) {
            node.put("subIssuesTotal", progress.total());
            node.put("subIssuesCompleted", progress.completed());
            node.put("subIssuesSource", progress.source());
        }
        return node;
    }

    private static void collect(Pattern pattern, @Nullable String text, Set<Integer> numbers) {
        if (text == null || text.isBlank()) return;
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int number;
            try {
                long value = Long.parseLong(matcher.group(1));
                if (value <= 0 || value > Integer.MAX_VALUE) continue;
                number = (int) value;
            } catch (NumberFormatException ignored) {
                // Longer than any issue number: not a reference.
                continue;
            }
            if (numbers.contains(number)) continue;
            numbers.add(number);
        }
    }

    private static @Nullable String firstNonBlank(@Nullable String a, @Nullable String b) {
        if (a != null && !a.isBlank()) return a;
        return (b != null && !b.isBlank()) ? b : null;
    }
}
