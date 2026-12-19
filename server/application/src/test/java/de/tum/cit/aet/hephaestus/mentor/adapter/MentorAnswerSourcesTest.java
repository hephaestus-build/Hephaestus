package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.AnswerSourceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** An answer's receipt names each source that a personal attempt can read in the person's terms (ADR 0157 decision 8). */
@Tag("unit")
class MentorAnswerSourcesTest {

    @Test
    void shouldNameEachKindInThePersonsTermsAndLeaveOutTheConversationAndTeamOnlyKinds() {
        Map<BasisKind, AnswerSourceKind> shown = new EnumMap<>(BasisKind.class);
        for (BasisKind kind : BasisKind.values()) {
            AnswerSourceKind named = MentorAnswerSources.shown(kind);
            if (named != null) shown.put(kind, named);
        }

        assertThat(shown)
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        BasisKind.GOAL, AnswerSourceKind.GOAL,
                        BasisKind.VERSION, AnswerSourceKind.WORK_ITEM,
                        BasisKind.RESULT, AnswerSourceKind.OBSERVATION,
                        BasisKind.ADVICE, AnswerSourceKind.ADVICE,
                        BasisKind.PROBLEM, AnswerSourceKind.PROBLEM,
                        BasisKind.DECISION, AnswerSourceKind.DECISION,
                        BasisKind.MESSAGE, AnswerSourceKind.MESSAGE));
    }
}
