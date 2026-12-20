package de.tum.cit.aet.hephaestus.core.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentor.checkin.CheckInRejectedException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRejectedException;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TrialRefusal;
import de.tum.cit.aet.hephaestus.work.integration.core.itemevent.ItemCaptureProblemAdvice;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ProblemTypeCatalogTest {

    @Test
    void shouldGiveEveryRegisteredProblemAndConversationReasonCopyInBothLanguages() {
        var english = MentoringCopy.catalog("en");
        var german = MentoringCopy.catalog("de");
        verifyCatalogs(english, german);
        Stream.of(ConversationRefusal.values())
                .map(ConversationRefusal::label)
                .forEach(label -> assertThat(german).containsKey(label.code()));
        Stream.of(ConversationRejectedException.Reason.values())
                .map(ConversationRejectedException.Reason::label)
                .forEach(label -> assertThat(german).containsKey(label.code()));
        Stream.of(CheckInRejectedException.Reason.values())
                .map(CheckInRejectedException.Reason::label)
                .forEach(label -> assertThat(german).containsKey(label.code()));
        Stream.of(TrialRefusal.values())
                .map(TrialRefusal::label)
                .forEach(label -> assertThat(german).containsKey(label.code()));
        Stream.of(ReviewRefusal.values())
                .map(ReviewRefusal::label)
                .forEach(label -> assertThat(german).containsKey(label.code()));
        Stream.of(ItemCaptureCode.values())
                .map(code -> MentoringCopy.code("work-unreadable.", ItemCaptureProblemAdvice.shown(code)))
                .forEach(code -> assertThat(german).containsKey(code));
    }

    @Test
    void shouldRejectACatalogMissingARegisteredProblemOrALanguageKey() {
        var english = new HashMap<>(MentoringCopy.catalog("en"));
        var german = new HashMap<>(MentoringCopy.catalog("de"));
        var key = "problem." + ProblemType.CHECK_IN_REJECTED.slug();
        english.remove(key);
        german.remove(key);
        assertThatThrownBy(() -> verifyCatalogs(english, german))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(key);

        english.put(key, "Try again.");
        assertThatThrownBy(() -> verifyCatalogs(english, german))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(key);
    }

    private static void verifyCatalogs(Map<String, String> english, Map<String, String> german) {
        assertThat(english.keySet()).containsExactlyInAnyOrderElementsOf(german.keySet());
        assertThat(english.values()).allSatisfy(text -> assertThat(text).isNotBlank());
        assertThat(german.values()).allSatisfy(text -> assertThat(text).isNotBlank());
        assertThat(english)
                .containsKeys(Stream.of(ProblemType.values())
                        .map(type -> "problem." + type.slug())
                        .toArray(String[]::new));
    }
}
