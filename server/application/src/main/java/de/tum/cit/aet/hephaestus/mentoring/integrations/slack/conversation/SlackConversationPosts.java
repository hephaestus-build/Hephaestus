package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import com.slack.api.model.Message;
import com.slack.api.model.block.ContextBlock;
import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.MarkdownBlock;
import com.slack.api.model.block.composition.PlainTextObject;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.WritePermit;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.web.markdown.ModelLinks;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** What Hephaestus's Slack messages look like: answer blocks, notification text, feedback buttons and post metadata. */
public final class SlackConversationPosts {

    private static final Pattern DELIVERY_KEY = Pattern.compile("(slack|task|channel|notify|card):v1:[0-9a-f]{40}");

    /** The most Markdown characters that Slack renders in one message. */
    private static final int MAX_MARKDOWN_CHARS = 12_000;

    private static final String CUT_LINE = "… The full answer is in Hephaestus.";

    /** Ends a reply that Slack shows only in part. */
    static final String CUT_NOTE = "\n\n" + CUT_LINE;

    /** Notifications show the start of the message text. */
    private static final int NOTIFICATION_CHARS = 280;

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

    /** Keep generated links and Slack mentions inert in the blocks and the notification. */
    public static SlackRequests.Write reply(
            SlackRequests.Destination destination,
            String stamp,
            String text,
            String marker,
            Set<String> hosts,
            WritePermit permit) {
        var blocks = Stream.concat(answer(text, hosts).stream(), aiLabelBlocks(null).stream())
                .toList();
        return new SlackRequests.Write(
                destination, stamp, notification(ModelLinks.neutralize(text, hosts)), marker, blocks, permit);
    }

    /**
     * A personal answer as one Markdown block under the model link rule. A longer answer is cut before the rule applies,
     * because a cut through a code span would leave its address open. A line after the block then says where the whole
     * answer is, so an open code block cannot take it in.
     */
    public static List<LayoutBlock> answer(String text, Set<String> linkHosts) {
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
        return List.of(block, contextLine(CUT_LINE));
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
     * workspace's work it answers about. It shows on the App Home and with each answer in Slack. "Workspace" alone would read as the Slack workspace, so the label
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
    public static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The {@link #aiLabel} line, in Slack's small context text. Plain text, so a workspace name is never markup. */
    public static List<LayoutBlock> aiLabelBlocks(@Nullable String workspaceName) {
        return List.of(contextLine(aiLabel(workspaceName)));
    }

    private static LayoutBlock contextLine(String text) {
        return ContextBlock.builder()
                .elements(List.of(PlainTextObject.builder().text(text).build()))
                .build();
    }
}
