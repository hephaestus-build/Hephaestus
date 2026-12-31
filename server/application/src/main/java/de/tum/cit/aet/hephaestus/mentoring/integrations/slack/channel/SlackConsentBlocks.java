package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel;

import static com.slack.api.model.block.Blocks.actions;
import static com.slack.api.model.block.Blocks.section;
import static com.slack.api.model.block.composition.BlockCompositions.markdownText;
import static com.slack.api.model.block.composition.BlockCompositions.plainText;
import static com.slack.api.model.block.element.BlockElements.asElements;
import static com.slack.api.model.block.element.BlockElements.button;

import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.composition.ConfirmationDialogObject;
import java.util.List;
import java.util.stream.Stream;

/**
 * The single source of truth for the in-channel Slack consent notice — its copy and its Block Kit rendering.
 * Rendered in two places so a member always gets the same transparency message and one-click control:
 *
 * <ul>
 *   <li>the one-time <strong>activation announcement</strong> posted to the whole channel on
 *       {@code PENDING → ACTIVE} ({@code SlackChannelConsentService});</li>
 *   <li>the <strong>just-in-time ephemeral notice</strong> shown only to a member who joins an already-active
 *       channel afterwards ({@code SlackChannelJoinNoticeHandler}).</li>
 * </ul>
 *
 * <p>The opt-out button carries a Slack {@code confirm} dialog and the stable
 * {@link #ACTION_PARTICIPANT_OPT_OUT} action id the interactivity router binds to the channel-message exclusion +
 * erase path. A plain-text fallback rides on the surrounding message for clients that cannot render the actions.
 */
public final class SlackConsentBlocks {

    /**
     * In-message one-click channel-message exclusion. Bound by {@code SlackInteractivityHandler} to person ingestion
     * opt-out + erase already-collected channel data, keyed on the acting Slack user id.
     */
    public static final String ACTION_PARTICIPANT_OPT_OUT = "participant_opt_out";

    private static final String ACTIVATION_LINE_1 = "*Hephaestus is now active in this channel.*";

    private static final String READERS_TITLE = "Who can read these threads in Hephaestus";

    /** What a channel is told before anyone but the people who posted in a thread can read it. */
    private static final List<String> READERS = List.of(
            "Members of this Hephaestus workspace can now read this channel’s threads even if they never posted in them. "
                    + "They must link their account from this Slack workspace and must not have opted out.",
            "Hephaestus shows a thread only if Slack confirms the reader can open this channel. It checks every time, "
                    + "including for admins. Guests and anyone reading a private channel must be channel members.",
            "Hephaestus stores channel messages and replies. It may use them in answers for those readers "
                    + "and in reviews for people who wrote in the thread. "
                    + "It also stores which channel members use Hephaestus and linked their Slack account, "
                    + "and shows that list to those readers. "
                    + "It does not reply here.");

    /** For a person who joins a channel that did not get the notice about its readers yet. */
    private static final String POSTED_ONLY_LINE =
            "Only people who posted in a thread and can still open this channel in "
                    + "Slack can read that thread in Hephaestus.";

    private static final String OPT_OUT_LABEL = "Do not use my channel messages";

    private static final String ACTIVATION_LINE_2 =
            "Hephaestus may use the messages and thread replies in this channel, including recent ones "
                    + "from before this notice. It uses them to record observations about software practices, such as "
                    + "code reviews, tests, issues, questions, and collaboration, on each person's private Practice "
                    + "profile, and to answer that person in the app.";

    /**
     * A notice is a member's first contact, so it says that AI writes what Hephaestus says and can be wrong (ADR 0124),
     * as the note on the sign-in page does.
     */
    private static final String CAN_BE_WRONG_LINE =
            "AI writes those observations and those answers, and can make mistakes. Check them against your work.";

    private static String optOutParagraph(String how) {
        return "To opt out, " + how + " or open App Home. Hephaestus deletes the messages it collected from you across "
                + "all monitored channels in this workspace. It also deletes review results and feedback about you based "
                + "on those messages. People with access to the thread can still read other people’s replies in "
                + "Hephaestus. Those replies, review results about other people, and answers can still quote your "
                + "messages. While you are opted out, you cannot read Slack threads in Hephaestus. Nothing changes in "
                + "Slack.";
    }

    private static final String WITH_BUTTON = "use the button below";
    private static final String WITHOUT_BUTTON = "select " + OPT_OUT_LABEL;

    private static final String LATE_JOIN_LINE_1 = "*You joined a channel where Hephaestus is active.*";

    private static final String LATE_JOIN_CONTEXT =
            "Hephaestus may use your messages and thread replies in this channel. "
                    + "It uses them to record observations about software practices on your private Practice profile, "
                    + "and to answer you in the app.";

    /** Ephemeral confirmation shown to a member right after they opt out via the in-message button. */
    private static final String CONFIRMATION_TEXT =
            "Your opt-out was recorded. Hephaestus deleted the messages already collected from you. "
                    + "It also deletes the observations and feedback about you that came from them.";

    private SlackConsentBlocks() {}

    /** The consent notice: copy plus a destructive button with a confirm dialog. Freshly built per call. */
    public static List<LayoutBlock> consentNotice() {
        return activationNotice();
    }

    public static List<LayoutBlock> activationNotice() {
        return notice(ACTIVATION_LINE_1, activation(WITH_BUTTON));
    }

    private static List<String> activation(String optOut) {
        return paragraphs(Stream.of(ACTIVATION_LINE_2, CAN_BE_WRONG_LINE), readers(optOut));
    }

    /** @param told whether the channel got the notice about its readers */
    public static List<LayoutBlock> lateJoinNotice(boolean told) {
        return notice(LATE_JOIN_LINE_1, lateJoin(told, WITH_BUTTON));
    }

    private static List<String> lateJoin(boolean told, String optOut) {
        return paragraphs(
                Stream.of(LATE_JOIN_CONTEXT, CAN_BE_WRONG_LINE),
                told
                        ? readers(optOut)
                        : Stream.of(POSTED_ONLY_LINE, "Hephaestus does not reply here.", optOutParagraph(optOut)));
    }

    /** The notice that opens an active channel to its readers. */
    public static List<LayoutBlock> readersNotice() {
        return notice("*" + READERS_TITLE + "*", readers(WITH_BUTTON).toList());
    }

    /** @param forReaders the notice of an active channel instead of the one that activates it */
    public static List<LayoutBlock> announcement(boolean forReaders) {
        return forReaders ? readersNotice() : activationNotice();
    }

    /** Exactly what {@link #readersNotice} says above its button, for the admin who decides whether to post it. */
    public static List<String> readersNoticeText() {
        return paragraphs(Stream.of(READERS_TITLE), readers(WITH_BUTTON));
    }

    private static Stream<String> readers(String optOut) {
        return Stream.concat(READERS.stream(), Stream.of(optOutParagraph(optOut)));
    }

    private static List<String> paragraphs(Stream<String> first, Stream<String> then) {
        return Stream.concat(first, then).toList();
    }

    private static List<LayoutBlock> notice(String title, List<String> paragraphs) {
        String text = title + "\n\n" + String.join("\n\n", paragraphs);
        return List.of(section(s -> s.text(markdownText(text))), optOutAction());
    }

    private static String fallback(String title, List<String> paragraphs) {
        return title + ". " + String.join(" ", paragraphs);
    }

    private static LayoutBlock optOutAction() {
        return actions(a -> a.elements(asElements(button(b -> b.text(plainText(OPT_OUT_LABEL))
                .actionId(ACTION_PARTICIPANT_OPT_OUT)
                .style("danger")
                .confirm(channelMessageOptOutConfirm())))));
    }

    // Plain text for notifications and accessibility tools, which show no button.

    public static String fallbackText() {
        return activationFallbackText();
    }

    public static String activationFallbackText() {
        return fallback("Hephaestus is now active in this channel", activation(WITHOUT_BUTTON));
    }

    public static String readersFallbackText() {
        return fallback(READERS_TITLE, readers(WITHOUT_BUTTON).toList());
    }

    public static String announcementFallbackText(boolean forReaders) {
        return forReaders ? readersFallbackText() : activationFallbackText();
    }

    public static String lateJoinFallbackText(boolean told) {
        return fallback("You joined a channel that Hephaestus monitors", lateJoin(told, WITHOUT_BUTTON));
    }

    /** The ephemeral opt-out confirmation shown to the member who just excluded their channel messages. */
    public static List<LayoutBlock> optOutConfirmation() {
        return List.of(section(s -> s.text(markdownText(CONFIRMATION_TEXT))));
    }

    public static String confirmationText() {
        return CONFIRMATION_TEXT;
    }

    /** The confirm dialog on the opt-out button — spells out the consequence before the irreversible erase. */
    public static ConfirmationDialogObject channelMessageOptOutConfirm() {
        return ConfirmationDialogObject.builder()
                .title(plainText("Stop using your channel messages?"))
                .text(plainText("Hephaestus stops using your messages in monitored channels. "
                        + "It also deletes the messages already collected from you, "
                        + "and the observations and feedback about you that came from them. "
                        + "Your direct messages with Hephaestus stay as they are."))
                .confirm(plainText("Do not use my messages"))
                .deny(plainText("Cancel"))
                .style("danger")
                .build();
    }
}
