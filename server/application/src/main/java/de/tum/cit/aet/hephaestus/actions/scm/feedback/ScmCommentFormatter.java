package de.tum.cit.aet.hephaestus.actions.scm.feedback;

import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.actions.spi.InlineComment;
import de.tum.cit.aet.hephaestus.actions.spi.RequestAnswerText;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.platform.web.ApplicationProperties;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

// Key the answer link by work so repeated reviews retain the same copy marker.
@Component
public class ScmCommentFormatter implements RequestAnswerText {

    private static final Pattern DELIVERY_TAG = Pattern.compile("<!-- hephaestus-diff-note-ck=([A-Za-z0-9_:-]+) -->");

    public static @Nullable String lastDeliveryKey(String body) {
        var markers = DeliveryKeys.trailingWorkMarkers(body);
        if (!markers.isEmpty()) {
            // A declared action that edited the copy added its own marker. The copy keeps the identity that it had.
            var copies = markers.stream()
                    .filter(marker -> !marker.part().equals(DeliveryKeys.ACTION_PART))
                    .toList();
            if (copies.size() != 1) return null;
            var marker = copies.getFirst();
            return marker.lane() != null || DeliveryKeys.isActionKey(marker.key())
                    ? marker.key() + ":" + marker.part()
                    : null;
        }
        // Earlier copies still have receipts. Correction and withdrawal can verify their existing tag.
        Matcher matcher = DELIVERY_TAG.matcher(body);
        String key = null;
        while (matcher.find()) key = matcher.group(1);
        return key;
    }

    private final String preferencesUrl;
    private final Workspaces workspaces;
    private final WorkspaceAddress addresses;

    public ScmCommentFormatter(
            ApplicationProperties applicationProperties, Workspaces workspaces, WorkspaceAddress addresses) {
        this.workspaces = workspaces;
        this.addresses = addresses;
        this.preferencesUrl = UriComponentsBuilder.fromUriString(
                        applicationProperties.webapp().url())
                .pathSegment("settings")
                .fragment("practice-feedback")
                .build()
                .encode()
                .toUriString();
    }

    /** Resolve links once, before a copy fence or provider request. */
    public Footer footer(CommentTarget.Item item) {
        String disclosure = "This feedback is AI-generated and can be inaccurate. " + respondLink(item);
        String settings = "<sub>[Why you see this and how to stop it](" + preferencesUrl + ")</sub>\n";
        return new Footer(
                item.workspaceId(),
                DISCLOSURE + "\n<sub>Practice review. " + disclosure + "</sub>\n" + settings,
                DISCLOSURE + "\n<sub>" + disclosure + "</sub>\n" + settings);
    }

    /** Immutable rendering for one target; it does not read settings or workspace data again. */
    public record Footer(long workspaceId, String summary, String lineNote) {
        public String summary(SummaryComment content) {
            String body = CommentText.summary(content);
            String marker = Objects.requireNonNullElse(content.writeMarker(), "");
            String provenance = provenanceLine(content.provenance());
            if (marker.isBlank()) return (appendDisclosure(body) + "\n" + provenance).stripTrailing();
            body = body.substring(0, body.length() - marker.length()).stripTrailing();
            return appendDisclosure(body) + "\n" + provenance + marker;
        }

        private String appendDisclosure(String sanitizedBody) {
            return sanitizedBody + "\n\n" + summary;
        }

        /** The whole text of a line note. {@code placement} is a hidden line that names how the tool places it, or empty. */
        public String note(InlineComment item, String placement) {
            return appendLineNotePrompt(CommentText.of(item.body()))
                    + "\n"
                    + provenanceLine(item.provenance())
                    + placement
                    + item.writeMarker();
        }

        public String appendLineNotePrompt(String sanitizedBody) {
            return sanitizedBody + "\n\n" + lineNote;
        }

        /**
         * The posted copy with other words. It keeps the link that Hephaestus put above the words and every marker, and
         * it gets the marker of the edit. The signed record of the earlier words goes.
         */
        public String edited(String posted, String untrusted, boolean ofSummary, String marker) {
            List<String> lines = posted.strip().lines().toList();
            String first = lines.isEmpty() ? "" : lines.getFirst();
            String header = OWN_HEADER.matcher(first).matches() ? first + "\n\n" : "";
            var markers = lines.subList(markersFrom(lines), lines.size()).stream()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith(PROVENANCE) && !line.equals(marker))
                    .collect(Collectors.toCollection(ArrayList::new));
            markers.add(marker);
            return header + CommentText.of(untrusted) + "\n\n" + (ofSummary ? summary : lineNote)
                    + String.join("\n", markers);
        }
    }

    private String respondLink(CommentTarget.Item item) {
        return "Answer or disagree in [Hephaestus](" + feedbackAddress(item.workspaceId(), item.itemId()) + ").";
    }

    /**
     * Marks an answer to a request comment. The answer has no feedback-copy receipt, so capture keeps the marker and
     * treats the comment's authorship as uncertain.
     */
    public static final String REQUEST_ANSWER_MARKER = "<!-- hephaestus-request-answer -->";

    /**
     * The body of an answer to a request comment: plain text, a link to the work's page, and its marker. Everyone who can
     * read the work reads the answer, so the link does not say that feedback exists.
     */
    @Override
    public String requestAnswer(long workspaceId, long itemId, String text) {
        return CommentText.of(text)
                + "\n\n[Open this work in Hephaestus]("
                + feedbackAddress(workspaceId, itemId)
                + ")\n"
                + REQUEST_ANSWER_MARKER;
    }

    /** The page in Hephaestus that holds the feedback on this work. */
    public String feedbackAddress(long workspaceId, long itemId) {
        String slug = workspaces
                .find(workspaceId)
                .orElseThrow(() -> new IllegalStateException("A review job's workspace exists"))
                .slug();
        return UriComponentsBuilder.fromUriString(addresses.of(slug))
                .pathSegment("feedback", Long.toString(itemId))
                .build()
                .encode()
                .toUriString();
    }

    /**
     * Starts the hidden line that carries the signed provenance record of a copy's words (EU AI Act Art. 50(2)). It sits
     * among the trailing markers. Copy comparison ignores it, as it ignores the footer, so a copy posted before records
     * existed stays the same copy. A withdrawn copy drops it, because its words are no longer generated.
     */
    public static final String PROVENANCE = "<!-- hephaestus-provenance:1 ";

    /** The provenance line of a record, ending in a line break; empty without a record. */
    public static String provenanceLine(@Nullable String jws) {
        return jws == null ? "" : PROVENANCE + jws + " -->\n";
    }

    /**
     * Where the disclosure footer starts. Everything between it and the trailing markers is the footer, which may change
     * wording, links and form at any time. The number names this rule; a footer that needs another one gets a new
     * marker, and readback keeps reading this one.
     */
    public static final String DISCLOSURE = "<!-- hephaestus-disclosure:1 -->";

    // Copies posted before the disclosure marker: their footer is the `<sub>` lines. CommentText escapes `<` outside a
    // code span, and a code span starts with a backtick, so only a footer line starts so.
    private static final Pattern UNMARKED_DISCLOSURE_LINE = Pattern.compile("^<sub>.*</sub>$");
    // The link that a writer puts above the words. CommentText escapes the bracket of a link, so no words are one.
    private static final Pattern OWN_HEADER = Pattern.compile(
            "\\*\\*\\[View [^\\]]*\\]\\(https?://\\S+\\)\\*\\*|In reply to \\[the review request\\]\\(https?://\\S+\\)");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{2,}");
    // A hidden marker that a writer appends; posted text escapes `<`, so no line of the words is one.
    private static final Pattern TRAILING_MARKER = Pattern.compile("^<!--.*-->$");

    /**
     * Whether a posted copy holds the words and markers of this copy, whatever disclosure footer it was posted with. The
     * footer's wording, links and form can change after a copy is posted: the host, the workspace's address or the text.
     * None of that makes it another copy, and the provider's copy is not edited to follow them.
     */
    public static boolean sameCopy(String posted, String expected) {
        return withoutDisclosure(posted).equals(withoutDisclosure(expected));
    }

    /**
     * Whether a posted copy ends with this copy's marker among its hidden markers. Readback asks one question: did this
     * write land? The marker names the copy, whose words never change once its write begins, so it answers that
     * question whatever words, escaping or footer the copy was posted with. The caller checks the author and the place.
     */
    public static boolean carries(String posted, String marker) {
        String wanted = marker.strip();
        List<String> lines = posted.strip().lines().toList();
        return !wanted.isEmpty()
                && lines.subList(markersFrom(lines), lines.size()).stream()
                        .map(String::strip)
                        .anyMatch(wanted::equals);
    }

    /** Where the hidden markers that end a copy start. */
    private static int markersFrom(List<String> lines) {
        int end = lines.size();
        while (end > 0
                && (lines.get(end - 1).isBlank()
                        || (TRAILING_MARKER.matcher(lines.get(end - 1).strip()).matches()
                                && !lines.get(end - 1).strip().equals(DISCLOSURE)))) end--;
        return end;
    }

    /** The words above the footer, then the trailing markers. */
    private static String withoutDisclosure(String body) {
        List<String> lines = body.strip().lines().toList();
        int end = markersFrom(lines);
        List<String> above = lines.subList(0, end);
        int footer = above.indexOf(DISCLOSURE);
        List<String> words = footer >= 0
                ? above.subList(0, footer)
                : above.stream()
                        .filter(line -> !UNMARKED_DISCLOSURE_LINE.matcher(line).matches())
                        .toList();
        String markers = String.join(
                "\n",
                lines.subList(end, lines.size()).stream()
                        .filter(line -> !line.isBlank())
                        .map(String::strip)
                        .filter(line -> !line.startsWith(PROVENANCE))
                        .toList());
        return BLANK_LINES.matcher(String.join("\n", words)).replaceAll("\n\n").strip() + "\n\0" + markers;
    }

    // Hephaestus appends its markers as the last lines of each copy; a marker-shaped comment earlier in the text,
    // such as one quoted in code, is not one of them.
    private static final Pattern MARKER_LINE = Pattern.compile("<!--[ ]*hephaestus[^<>]*-->");

    public static String withdrawnCopyBody(String original) {
        List<String> lines = original.stripTrailing().lines().toList();
        int first = lines.size();
        while (first > 0
                && (lines.get(first - 1).isBlank()
                        || MARKER_LINE.matcher(lines.get(first - 1).strip()).matches())) first--;
        var body = new StringBuilder("This feedback was withdrawn.");
        for (String line : lines.subList(first, lines.size()))
            if (!line.isBlank() && !line.strip().startsWith(PROVENANCE))
                body.append("\n").append(line.strip());
        return body.toString();
    }
}
