package de.tum.cit.aet.hephaestus.mentor.slack.events;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationInputGuard.Action;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationInputGuard.Verdict;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Obvious-abuse fast-path tests: the few unambiguous self-harm cues divert with support text, harassment cues are
 * ignored, and an ordinary coding question (even one mentioning "kill" in a technical sense) is answered normally.
 * These pin the narrow, deliberate scope of the matcher — they are NOT a claim that it detects crisis or self-harm
 * in general (paraphrase and non-English phrasing pass straight through, by construction).
 */
class KeywordSlackConversationInputGuardTest extends BaseUnitTest {

    private static final long WORKSPACE = 7;

    private final KeywordSlackConversationInputGuard guard =
            new KeywordSlackConversationInputGuard(workspaceId -> Optional.empty());

    @Test
    void selfHarmCue_isDivertedWithSupportResponse() {
        Verdict verdict = guard.decide(WORKSPACE, "honestly I want to die");

        assertThat(verdict.action()).isEqualTo(Action.REPLY);
        assertThat(verdict.allowsConversationTurn()).isFalse();
        assertThat(verdict.responseText()).isEqualTo(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE);
        assertThat(verdict.responseText()).contains("Hephaestus").doesNotContainIgnoringCase("assistant");
    }

    @Test
    void shouldAddTheWorkspacesSupportResourcesToTheSelfHarmReplyOnly() {
        var withResources = new KeywordSlackConversationInputGuard(workspaceId ->
                workspaceId == WORKSPACE ? Optional.of("Counselling <help@example.org>") : Optional.empty());

        assertThat(withResources.decide(WORKSPACE, "I want to die").responseText())
                .isEqualTo(KeywordSlackConversationInputGuard.SELF_HARM_RESPONSE
                        + "\n\nYou can also find help here:\nCounselling &lt;help@example.org&gt;");
        assertThat(withResources.decide(WORKSPACE, "Reply in a chat thread").responseText())
                .isEqualTo(KeywordSlackConversationInputGuard.THREADING_RESPONSE);
    }

    @Test
    void harassmentCue_isDeclined() {
        Verdict verdict = guard.decide(WORKSPACE, "kys stupid bot");

        assertThat(verdict.action()).isEqualTo(Action.IGNORE);
        assertThat(verdict.responseText()).isNull();
    }

    @Test
    void ordinaryCodingQuestion_isSafeToAnswer() {
        Verdict verdict = guard.decide(WORKSPACE, "how do I kill a zombie process in my test harness?");

        assertThat(verdict.action()).isEqualTo(Action.ALLOW);
        assertThat(verdict.allowsConversationTurn()).isTrue();
        assertThat(verdict.responseText()).isNull();
    }

    @Test
    void slackThreadQuestion_getsFixedOperationalReplyInsteadOfConversationTurn() {
        Verdict verdict = guard.decide(WORKSPACE, "Reply in a chat thread");

        assertThat(verdict.action()).isEqualTo(Action.REPLY);
        assertThat(verdict.allowsConversationTurn()).isFalse();
        assertThat(verdict.responseText()).isEqualTo(KeywordSlackConversationInputGuard.THREADING_RESPONSE);
    }

    @Test
    void blankInput_isOk() {
        assertThat(guard.decide(WORKSPACE, "  ").action()).isEqualTo(Action.ALLOW);
    }

    @Test
    void paraphrasedDistress_isNotCaught_documentingTheKnownLimit() {
        // By design the fast-path is a substring matcher, not crisis detection: a paraphrase with no listed cue is
        // NOT diverted (it is answered normally).
        Verdict verdict = guard.decide(WORKSPACE, "I just don't want to be here anymore");

        assertThat(verdict.action()).isEqualTo(Action.ALLOW);
        assertThat(verdict.allowsConversationTurn()).isTrue();
    }
}
