package de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel;

import static org.assertj.core.api.Assertions.assertThat;

import com.slack.api.model.block.ActionsBlock;
import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.element.ButtonElement;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Copy/rendering guards for the shared consent notice. The notice must carry the one-click opt-out button with the
 * stable {@code participant_opt_out} action id (the interactivity router binds it to the erase path) and a plain,
 * buzzword-free fallback — a regression on either would silently break the transparency + control contract.
 */
class SlackConsentBlocksTest extends BaseUnitTest {

    @Test
    void newlyRenderedChannelNoticesUseTheProductName() {
        assertThat(SlackConsentBlocks.activationNotice().toString())
                .contains("answer that person in the app")
                .doesNotContainPattern("\\bConversation\\b");
        assertThat(SlackConsentBlocks.lateJoinNotice().toString())
                .contains("answer you in the app")
                .doesNotContainPattern("\\bConversation\\b");
        // Slack refuses a message whose confirm dialog has a longer text.
        assertThat(SlackConsentBlocks.channelMessageOptOutConfirm().getText().getText())
                .hasSizeLessThanOrEqualTo(300)
                .contains("Your direct messages with Hephaestus stay as they are.")
                .doesNotContainPattern("\\bConversation\\b");
    }

    @Test
    void consentNotice_carriesTheOneClickOptOutButton() {
        List<LayoutBlock> blocks = SlackConsentBlocks.consentNotice();

        assertThat(blocks).isNotEmpty();
        ButtonElement optOut = blocks.stream()
                .filter(ActionsBlock.class::isInstance)
                .map(ActionsBlock.class::cast)
                .flatMap(a -> a.getElements().stream())
                .filter(ButtonElement.class::isInstance)
                .map(ButtonElement.class::cast)
                .filter(b -> SlackConsentBlocks.ACTION_PARTICIPANT_OPT_OUT.equals(b.getActionId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("consent notice is missing the participant_opt_out button"));

        // Destructive action → danger style + a confirm dialog before the irreversible erase.
        assertThat(optOut.getText().getText()).isEqualTo("Do not use my channel messages");
        assertThat(optOut.getStyle()).isEqualTo("danger");
        assertThat(optOut.getConfirm()).isNotNull();
    }

    @Test
    void fallbackText_isPlainLanguage_noAiBuzzwords() {
        // Plain-language transparency: say what is read in concrete terms, not "AI-powered" marketing copy.
        assertThat(SlackConsentBlocks.fallbackText())
                .isNotBlank()
                .contains(
                        "may use the messages and thread replies",
                        "including recent ones from before this notice",
                        "record observations about software practices, such as code reviews, tests, issues, questions,"
                                + " and collaboration, on each person's private Practice profile",
                        "Hephaestus will not reply in this channel",
                        "deletes the messages that Hephaestus already collected from you,"
                                + " and the observations and feedback about you that came from them",
                        "Do not use my channel messages")
                .doesNotContain("AI-powered", "Opt me out", "Exclude my channel messages", "—", ";")
                .doesNotContainPattern("\\bConversation\\b");
    }

    @Test
    void activationNotice_doesNotLinkToWorkspaceDashboard() {
        assertThat(SlackConsentBlocks.activationNotice().toString())
                .doesNotContain("Open Hephaestus", "workspace dashboard", "https://");
        assertThat(SlackConsentBlocks.activationFallbackText()).doesNotContain("Open Hephaestus", "https://");
    }

    @Test
    void lateJoinText_isSpecificToLateJoiner() {
        assertThat(SlackConsentBlocks.lateJoinFallbackText())
                .contains(
                        "You joined a channel that Hephaestus monitors",
                        "may use your messages and thread replies",
                        "record observations about software practices on your private Practice profile",
                        "You can manage this at any time in App Home")
                .doesNotContain("Starting now")
                .doesNotContainPattern("\\bConversation\\b");
    }

    @Test
    void shouldSayInEveryNoticeWhoElseGetsTheMessages() {
        assertThat(List.of(
                        SlackConsentBlocks.activationNotice().toString(),
                        SlackConsentBlocks.activationFallbackText(),
                        SlackConsentBlocks.lateJoinNotice().toString(),
                        SlackConsentBlocks.lateJoinFallbackText()))
                .allSatisfy(notice -> assertThat(notice)
                        .contains("It also uses them in its reviews and answers"
                                + " for other people who wrote in the same thread."
                                + " A workspace admin can try a practice on a thread"
                                + " and read the lines the trial quotes."));
    }

    @Test
    void shouldSayThatAiCanMakeMistakesWhenAMemberFirstMeetsHephaestusInAChannel() {
        assertThat(List.of(
                        SlackConsentBlocks.activationNotice().toString(),
                        SlackConsentBlocks.activationFallbackText(),
                        SlackConsentBlocks.lateJoinNotice().toString(),
                        SlackConsentBlocks.lateJoinFallbackText()))
                .allSatisfy(notice -> assertThat(notice)
                        .contains("AI writes those observations and those answers, and can make mistakes."
                                + " Check them against your work."));
    }
}
