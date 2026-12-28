package de.tum.cit.aet.hephaestus.mentor.slack.channel;

import static com.slack.api.model.block.Blocks.actions;
import static com.slack.api.model.block.Blocks.section;
import static com.slack.api.model.block.composition.BlockCompositions.markdownText;
import static com.slack.api.model.block.composition.BlockCompositions.plainText;
import static com.slack.api.model.block.element.BlockElements.asElements;
import static com.slack.api.model.block.element.BlockElements.button;

import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.composition.ConfirmationDialogObject;
import java.util.List;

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

    private static final String OTHER_USES_LINE =
            "It also uses them in its reviews and answers for other people who wrote in the same thread. "
                    + "A workspace admin can try a practice on a thread, and then reads the lines that the trial quotes.";

    private static final String ACTIVATION_LINE_2 =
            "Hephaestus may use the messages and thread replies in this channel, including recent ones "
                    + "from before this notice. It uses them to record observations about software practices, such as "
                    + "code reviews, tests, issues, questions, and collaboration, on each person's private Practice "
                    + "profile, and to answer that person in the app. "
                    + OTHER_USES_LINE;

    /**
     * A notice is a member's first contact, so it says that AI writes what Hephaestus says and can be wrong (ADR 0124),
     * in the words of the web app's {@code feedback-trust.ts}.
     */
    private static final String CAN_BE_WRONG_LINE =
            "AI writes those observations and those answers, and can make mistakes. Check them against your work.";

    private static final String SHARED_LINE = "Hephaestus will not reply in this channel. "
            + "You can tell Hephaestus to stop using your own channel messages at any time. "
            + "This also deletes the messages that Hephaestus already collected from you, "
            + "and the observations and feedback about you that came from them.";

    private static final String LATE_JOIN_LINE_1 = "*You joined a channel where Hephaestus is active.*";

    private static final String LATE_JOIN_CONTEXT =
            "Hephaestus may use your messages and thread replies in this channel. "
                    + "It uses them to record observations about software practices on your private Practice profile, "
                    + "and to answer you in the app. "
                    + OTHER_USES_LINE;

    private static final String MANAGE_LINE = "You can manage this at any time in App Home.";

    /** Plain-text fallback for the notice (no mrkdwn), shown in notifications + by accessibility tools. */
    private static final String FALLBACK_TEXT = String.join(
            " ",
            "Hephaestus is now active in this channel.",
            ACTIVATION_LINE_2,
            CAN_BE_WRONG_LINE,
            "Hephaestus will not reply in this channel.",
            "To stop the use of your own channel messages, select Do not use my channel messages.",
            "This also deletes the messages that Hephaestus already collected from you, "
                    + "and the observations and feedback about you that came from them.");

    private static final String LATE_JOIN_FALLBACK_TEXT = String.join(
            " ",
            "You joined a channel that Hephaestus monitors.",
            LATE_JOIN_CONTEXT,
            CAN_BE_WRONG_LINE,
            "Hephaestus will not reply in this channel.",
            MANAGE_LINE);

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
        return List.of(noticeText(ACTIVATION_LINE_1, ACTIVATION_LINE_2), optOutAction());
    }

    public static List<LayoutBlock> lateJoinNotice() {
        return List.of(noticeText(LATE_JOIN_LINE_1, LATE_JOIN_CONTEXT + " " + MANAGE_LINE), optOutAction());
    }

    private static LayoutBlock noticeText(String line1, String line2) {
        return section(s -> s.text(markdownText(String.join("\n\n", line1, line2, CAN_BE_WRONG_LINE, SHARED_LINE))));
    }

    private static LayoutBlock optOutAction() {
        return actions(a -> a.elements(asElements(button(b -> b.text(plainText("Do not use my channel messages"))
                .actionId(ACTION_PARTICIPANT_OPT_OUT)
                .style("danger")
                .confirm(channelMessageOptOutConfirm())))));
    }

    public static String fallbackText() {
        return activationFallbackText();
    }

    public static String activationFallbackText() {
        return FALLBACK_TEXT;
    }

    public static String lateJoinFallbackText() {
        return LATE_JOIN_FALLBACK_TEXT;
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
