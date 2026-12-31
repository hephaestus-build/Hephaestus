package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel;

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
        assertThat(SlackConsentBlocks.lateJoinNotice(true).toString())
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
                        "It does not reply here",
                        "deletes the messages it collected from you across all monitored channels in this workspace",
                        "People with access to the thread can still read other people",
                        "review results about other people, and answers can still quote your messages",
                        "While you are opted out, you cannot read Slack threads in Hephaestus",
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
        assertThat(SlackConsentBlocks.lateJoinFallbackText(true))
                .contains(
                        "You joined a channel that Hephaestus monitors",
                        "may use your messages and thread replies",
                        "record observations about software practices on your private Practice profile",
                        "or open App Home")
                .doesNotContain("Starting now")
                .doesNotContainPattern("\\bConversation\\b");
    }

    @Test
    void shouldSayOnceInEachNoticeWhoCanReadTheChannelThatIsTold() {
        assertThat(List.of(
                        SlackConsentBlocks.activationNotice().toString(),
                        SlackConsentBlocks.activationFallbackText(),
                        SlackConsentBlocks.lateJoinNotice(true).toString(),
                        SlackConsentBlocks.lateJoinFallbackText(true),
                        SlackConsentBlocks.readersNotice().toString(),
                        SlackConsentBlocks.readersFallbackText()))
                .allSatisfy(notice -> assertThat(notice)
                        .containsOnlyOnce("can now read this channel’s threads even if they never posted in them")
                        .containsOnlyOnce("in reviews for people who wrote in the thread")
                        .containsOnlyOnce("To opt out, ")
                        .containsOnlyOnce("stores which channel members use Hephaestus and linked their Slack account")
                        .containsOnlyOnce("answers can still quote your messages")
                        .containsOnlyOnce("While you are opted out, you cannot read Slack threads in Hephaestus"));
    }

    @Test
    void shouldNotNameOtherReadersToAPersonWhoJoinsAChannelThatWasNotTold() {
        assertThat(List.of(
                        SlackConsentBlocks.lateJoinNotice(false).toString(),
                        SlackConsentBlocks.lateJoinFallbackText(false)))
                .allSatisfy(notice -> assertThat(notice)
                        .contains("Only people who posted in a thread and can still open this channel")
                        .doesNotContain("even if they never posted"));
    }

    @Test
    void shouldShowTheAdminExactlyWhatTheChannelGets() {
        String posted = SlackConsentBlocks.readersNotice().toString();

        assertThat(SlackConsentBlocks.readersNoticeText())
                .allSatisfy(paragraph -> assertThat(posted).contains(paragraph));
    }

    @Test
    void shouldSayThatAiCanMakeMistakesWhenAMemberFirstMeetsHephaestusInAChannel() {
        assertThat(List.of(
                        SlackConsentBlocks.activationNotice().toString(),
                        SlackConsentBlocks.activationFallbackText(),
                        SlackConsentBlocks.lateJoinNotice(true).toString(),
                        SlackConsentBlocks.lateJoinFallbackText(true)))
                .allSatisfy(notice -> assertThat(notice)
                        .contains("AI writes those observations and those answers, and can make mistakes."
                                + " Check them against your work."));
    }
}
