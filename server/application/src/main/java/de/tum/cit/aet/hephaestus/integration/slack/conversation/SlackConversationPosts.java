package de.tum.cit.aet.hephaestus.integration.slack.conversation;

import com.slack.api.model.Message;
import com.slack.api.model.block.ContextActionsBlock;
import com.slack.api.model.block.ContextBlock;
import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.MarkdownBlock;
import com.slack.api.model.block.composition.FeedbackButtonObject;
import com.slack.api.model.block.composition.PlainTextObject;
import com.slack.api.model.block.element.FeedbackButtonsElement;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.core.ModelLinks;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackTs;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** What Hephaestus's Slack messages look like: answer blocks, notification text, feedback buttons and post metadata. */
public final class SlackConversationPosts {

    private static final String NOTICE_EVENT_TYPE = "heph_notice";

    private static final Pattern DELIVERY_KEY = Pattern.compile("(slack|task|channel|notify|card):v1:[0-9a-f]{40}");

    /** The {@code action_id} of the feedback buttons under an answer in a Slack thread. */
    public static final String FEEDBACK_ACTION = "heph_feedback";

    static final String FAILED_REPLY = "Hephaestus could not finish this reply. Try again.";

    /** The most Markdown characters that Slack renders in one message. */
    private static final int MAX_MARKDOWN_CHARS = 12_000;

    private static final String CUT_LINE = "… The full answer is in Hephaestus.";

    /** Ends a reply that Slack shows only in part. */
    static final String CUT_NOTE = "\n\n" + CUT_LINE;

    /** Notifications show the start of the message text. */
    private static final int NOTIFICATION_CHARS = 280;

    private static final char FEEDBACK_SEPARATOR = ':';

    private SlackConversationPosts() {}

    /** Tags a post with the facts that readback and restore need. */
    public static Message.Metadata metadata(SlackPayload delivery) {
        return new Message.Metadata(DeliveryKeys.SLACK_EVENT_TYPE, delivery.toMetadata());
    }

    static boolean hasDeliveryType(Message message) {
        var metadata = message.getMetadata();
        return metadata != null && DeliveryKeys.SLACK_EVENT_TYPE.equals(metadata.getEventType());
    }

    static Optional<SlackPayload> payload(Message message) {
        var metadata = message.getMetadata();
        if (metadata == null || !DeliveryKeys.SLACK_EVENT_TYPE.equals(metadata.getEventType())) return Optional.empty();
        return SlackPayload.fromMetadata(metadata.getEventPayload())
                .filter(p -> DELIVERY_KEY.matcher(p.key()).matches())
                .filter(p -> !p.kind().covers() || !p.covers().isEmpty())
                .filter(p -> p.covers().stream().allMatch(ts -> SlackTs.toEpochMicros(ts) != null));
    }

    static Message.Metadata noticeMetadata(String deliveryKey) {
        return metadata(new SlackPayload(SlackKind.NOTIFY, deliveryKey, List.of(), null));
    }

    static boolean isNoticeOf(Message message, String deliveryKey) {
        return payload(message)
                .filter(delivery ->
                        delivery.kind() == SlackKind.NOTIFY && delivery.key().equals(deliveryKey))
                .isPresent();
    }

    /** Used by SlackConsentAdapter. BL-SLACK-TRANSPORT unit 5 removes this writer and its reader. */
    static Message.Metadata noticeMetadata(UUID actionId) {
        return Message.Metadata.builder()
                .eventType(NOTICE_EVENT_TYPE)
                .eventPayload(Map.of("action_id", actionId.toString()))
                .build();
    }

    static boolean isNoticeOf(Message message, UUID actionId) {
        var metadata = message.getMetadata();
        return metadata != null
                && NOTICE_EVENT_TYPE.equals(metadata.getEventType())
                && metadata.getEventPayload() != null
                && actionId.toString()
                        .equals(String.valueOf(metadata.getEventPayload().get("action_id")));
    }

    /** Whether Slack returned a post with this delivery key. */
    static boolean isPostOf(Message message, String deliveryKey) {
        return payload(message)
                .filter(delivery -> delivery.key().equals(deliveryKey))
                .isPresent();
    }

    /**
     * Hephaestus's Markdown as one Markdown block, cut with a note when Slack cannot show all of it.
     *
     * @param linkHosts the hosts whose links stay links, as for {@link ModelLinks#neutralize}
     */
    public static List<LayoutBlock> markdown(String text, Set<String> linkHosts) {
        String shown = text.length() <= MAX_MARKDOWN_CHARS ? text : shownText(text, linkHosts) + CUT_NOTE;
        return List.of(MarkdownBlock.builder().text(shown).build());
    }

    /**
     * A mentor answer as one Markdown block under the model link rule. A longer answer is cut before the rule applies,
     * because a cut through a code span would leave its address open. A line after the block then says where the whole
     * answer is, so an open code block cannot take it in.
     */
    static List<LayoutBlock> answer(String text, Set<String> linkHosts) {
        String shown = ModelLinks.neutralize(text, linkHosts);
        int room = Math.min(text.length(), MAX_MARKDOWN_CHARS);
        boolean cut = false;
        while (shown.length() > MAX_MARKDOWN_CHARS) {
            String start = start(text, room);
            cut = start.length() < text.length();
            shown = ModelLinks.neutralize(start, linkHosts);
            // Cut by what is over, and at most in half, because the rule's code fences grow with the longest backtick
            // run.
            room = Math.max(start.length() / 2, start.length() - (shown.length() - MAX_MARKDOWN_CHARS));
        }
        LayoutBlock block = MarkdownBlock.builder().text(shown).build();
        if (!cut) return List.of(block);
        return List.of(
                block,
                ContextBlock.builder()
                        .elements(
                                List.of(PlainTextObject.builder().text(CUT_LINE).build()))
                        .build());
    }

    /** At most {@code room} characters of {@code text}, up to a paragraph, line or word end where one is near. */
    private static String start(String text, int room) {
        if (text.length() <= room) return text;
        for (String boundary : List.of("\n\n", "\n", " ")) {
            int end = text.lastIndexOf(boundary, room);
            if (end > room / 2) return text.substring(0, end);
        }
        return text.substring(0, room > 0 && Character.isHighSurrogate(text.charAt(room - 1)) ? room - 1 : room);
    }

    /**
     * What one Markdown block shows of {@code text}, without the cut note. A cut can open a code span that held an
     * address, so the link rule reads the start again; that can lengthen it, even more than twice, so the start shrinks
     * in proportion until it fits.
     */
    static String shownText(String text, Set<String> linkHosts) {
        if (text.length() <= MAX_MARKDOWN_CHARS) return text;
        int room = MAX_MARKDOWN_CHARS - CUT_NOTE.length();
        int keep = room;
        while (true) {
            String shown = ModelLinks.neutralize(text.substring(0, keep), linkHosts);
            if (shown.length() <= room) return shown;
            keep = (int) ((long) keep * room / shown.length());
        }
    }

    /**
     * Hephaestus's reply in Slack ({@link #reply}).
     *
     * @param shown each result, problem and piece of feedback the reply shows, with the quote that shows it
     * @param withheld whether the reply leaves out a source that the reader can no longer read
     */
    record Reply(String text, List<Shown> shown, boolean withheld) {

        /** @param start where the quote begins in the reply's text */
        record Shown(ConversationLinkDTO.Kind kind, UUID id, String quote, int start) {}

        /**
         * @param whole the feedback whose every quote Slack shows
         * @param partly the feedback of which Slack shows some words but not all
         */
        record Seen(List<UUID> whole, List<UUID> partly) {
            static final Seen NOTHING = new Seen(List.of(), List.of());
        }

        /**
         * What {@code shownText}, the part of the reply Slack shows, shows of each piece of feedback. A piece is shown
         * when each of its quotes is whole there. A piece of which Slack shows some words but not all is partly shown:
         * a quote cut inside, or one of two quotes cut off. Its receipt would hold words that Slack never showed.
         */
        Seen shownIn(String shownText) {
            Map<UUID, List<Visible>> quotes = new LinkedHashMap<>();
            for (Shown link : shown) {
                if (link.kind() == ConversationLinkDTO.Kind.FEEDBACK) {
                    quotes.computeIfAbsent(link.id(), id -> new ArrayList<>()).add(visible(link, shownText));
                }
            }
            List<UUID> whole = new ArrayList<>();
            List<UUID> partly = new ArrayList<>();
            quotes.forEach((id, seen) -> {
                if (seen.stream().allMatch(Visible.WHOLE::equals)) whole.add(id);
                else if (!seen.stream().allMatch(Visible.NONE::equals)) partly.add(id);
            });
            return new Seen(whole, partly);
        }

        private enum Visible {
            WHOLE,
            PART,
            NONE,
        }

        /**
         * How much of one quote {@code shownText} shows. When Slack shows the start of the reply, a cut after the quote
         * marker and before the quote's end shows part of its words.
         */
        private Visible visible(Shown link, String shownText) {
            if (shownText.contains(link.quote())) return Visible.WHOLE;
            int marker = link.start() + QUOTE_MARKER.length();
            return text.startsWith(shownText) && shownText.length() > marker ? Visible.PART : Visible.NONE;
        }
    }

    /** Each of Hephaestus's messages as the app shows it: its text, then what it showed, quoted. */
    static Reply reply(List<ConversationEntryDTO> messages, Set<String> linkHosts) {
        StringBuilder raw = new StringBuilder();
        List<ConversationLinkDTO> links = new ArrayList<>();
        List<String> quotes = new ArrayList<>();
        boolean withheld = false;
        for (ConversationEntryDTO message : messages) {
            paragraph(raw, message.text());
            for (ConversationLinkDTO link : message.links()) {
                String text = link.text();
                if (!link.available() || text == null) {
                    // The reader can no longer read it, so the reply quotes nothing of it.
                    withheld = true;
                    continue;
                }
                String quote = quote(text);
                paragraph(raw, quote);
                links.add(link);
                quotes.add(quote);
            }
        }
        // The link rule reads the reply as Slack does: as one text, since parts can join into one block.
        String text = ModelLinks.neutralize(raw.toString(), linkHosts);
        List<Reply.Shown> shown = new ArrayList<>();
        int from = 0;
        for (int index = 0; index < links.size(); index++) {
            ConversationLinkDTO link = links.get(index);
            String quote = ModelLinks.neutralize(quotes.get(index), linkHosts);
            int start = text.indexOf(quote, from);
            if (start < 0) {
                // The rule changed the quote in its context, so this reply never counts it as shown.
                shown.add(new Reply.Shown(link.kind(), link.id(), quotes.get(index), text.length()));
                continue;
            }
            shown.add(new Reply.Shown(link.kind(), link.id(), quote, start));
            from = start + quote.length();
        }
        return new Reply(text, shown, withheld);
    }

    private static void paragraph(StringBuilder text, String part) {
        if (part.isBlank()) {
            return;
        }
        if (!text.isEmpty()) {
            text.append("\n\n");
        }
        text.append(part);
    }

    private static final String QUOTE_MARKER = "> ";

    private static String quote(String text) {
        return QUOTE_MARKER + text.strip().replace("\n", "\n" + QUOTE_MARKER);
    }

    /** The plain text that notifications and screen readers show: the start of the message on one line. */
    public static String notification(String text) {
        String line = text.replaceAll("[*_`#>~]", "").replaceAll("\\s+", " ").strip();
        if (line.length() <= NOTIFICATION_CHARS) {
            return line.isEmpty() ? "Hephaestus replied." : line;
        }
        int cut = line.lastIndexOf(' ', NOTIFICATION_CHARS);
        return line.substring(0, cut > 0 ? cut : NOTIFICATION_CHARS) + "…";
    }

    /**
     * Says that the reader talks with an AI system (EU AI Act Art. 50(1); 50(5) asks for it clearly, at the first
     * interaction at the latest). It also names the Hephaestus workspace that uses it, so the reader knows which
     * workspace's work it answers about. It shows on the App Home and on the first answer of each DM and thread; Slack shows Hephaestus
     * as an app, so later answers do not repeat it. "Workspace" alone would read as the Slack workspace, so the label
     * says "in Hephaestus". The web app's disclosure under the conversation says the same.
     *
     * @param workspaceName the Hephaestus workspace's name; {@code null} when it cannot be read
     */
    public static String aiLabel(@Nullable String workspaceName) {
        String workspace = workspaceName == null || workspaceName.isBlank()
                ? "this workspace"
                : "the " + workspaceName.strip() + " workspace";
        return "Hephaestus is an AI system that " + workspace + " in Hephaestus uses. Its answers can be wrong.";
    }

    /** Slack reads {@code &}, {@code <} and {@code >} in mrkdwn and in a message's fallback text as markup. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The {@link #aiLabel} line, in Slack's small context text. Plain text, so a workspace name is never markup. */
    public static List<LayoutBlock> aiLabelBlocks(@Nullable String workspaceName) {
        return List.of(ContextBlock.builder()
                .elements(List.of(
                        PlainTextObject.builder().text(aiLabel(workspaceName)).build()))
                .build());
    }

    /**
     * What closes an answer: the AI label on the first answer of a DM or thread, then in a thread the feedback buttons.
     */
    static List<LayoutBlock> answerFooter(
            UUID answerId, boolean firstAnswer, boolean inThread, @Nullable String workspaceName) {
        return Stream.concat(
                        (firstAnswer ? aiLabelBlocks(workspaceName) : List.<LayoutBlock>of()).stream(),
                        (inThread ? feedbackButtons(answerId) : List.<LayoutBlock>of()).stream())
                .toList();
    }

    /** Helpful and Not helpful buttons that vote on Hephaestus's answer. */
    static List<LayoutBlock> feedbackButtons(UUID answerId) {
        FeedbackButtonsElement buttons = FeedbackButtonsElement.builder()
                .actionId(FEEDBACK_ACTION)
                .positiveButton(
                        button("Helpful", ConversationEntry.Vote.HELPFUL, answerId, "Mark this answer as helpful"))
                .negativeButton(button(
                        "Not helpful", ConversationEntry.Vote.NOT_HELPFUL, answerId, "Mark this answer as not helpful"))
                .build();
        return List.of(ContextActionsBlock.builder().elements(List.of(buttons)).build());
    }

    private static FeedbackButtonObject button(String label, ConversationEntry.Vote vote, UUID answerId, String a11y) {
        return FeedbackButtonObject.builder()
                .text(PlainTextObject.builder().text(label).build())
                .value(vote.name() + FEEDBACK_SEPARATOR + answerId)
                .accessibilityLabel(a11y)
                .build();
    }

    /** A vote that a feedback button carries. */
    public record Feedback(UUID entryId, ConversationEntry.Vote vote) {}

    /** Reads the value of a clicked feedback button. */
    public static Optional<Feedback> feedback(String value) {
        int separator = value.indexOf(FEEDBACK_SEPARATOR);
        if (separator < 0) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Feedback(
                    UUID.fromString(value.substring(separator + 1)),
                    ConversationEntry.Vote.valueOf(value.substring(0, separator))));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    /** The reply to a turn that failed: its reason when it has one. */
    static String failedReply(@Nullable String error) {
        return error == null || error.isBlank() ? FAILED_REPLY : error;
    }
}
