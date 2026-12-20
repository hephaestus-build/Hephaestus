package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A developer's answer to feedback, its rating, note and disagreement included, stays the developer's alone (ADR 0047,
 * ADR 0164 amendment of 2026-12-05). A wire type that carries the rating, or the developer's full response, is therefore
 * one that only the developer reads. {@code StaffRoutesReturnNoPrivateContentTest} holds the staff side.
 */
class FeedbackAnswerPrivacyArchTest extends HephaestusArchitectureTest {

    /** The developer's own response and the request that sets it. */
    private static final Set<String> CARRY_THE_RATING = Set.of("FeedbackResponseDTO", "FeedbackResponseRequestDTO");

    /** Reads of the developer's own feedback: their practice profile and their practice pages. */
    private static final Set<String> HOLD_THE_FULL_RESPONSE = Set.of("OwnFeedbackRefDTO", "PracticePageFeedbackDTO");

    @Test
    void onlyTheDevelopersOwnTypesCarryTheirRating() {
        assertThat(dtosWithAFieldOf(FeedbackUsefulness.class))
                .as("DTOs that carry a developer's rating of feedback, which no admin may read")
                .isSubsetOf(CARRY_THE_RATING);
    }

    @Test
    void onlyTheDevelopersOwnReadsHoldTheirFullResponse() {
        assertThat(dtosWithAFieldOf(FeedbackResponseDTO.class))
                .as("DTOs that hold a developer's full response, which no admin may read")
                .isSubsetOf(HOLD_THE_FULL_RESPONSE);
    }

    /**
     * The wire types with a field of {@code type}, also as a type argument such as {@code List<type>}. Only a type that
     * ends in {@code DTO} reaches the generated spec, so the other records are not on the wire.
     */
    private static List<String> dtosWithAFieldOf(Class<?> type) {
        return classes.stream()
                .filter(c -> c.getSimpleName().endsWith("DTO"))
                .filter(c -> c.getFields().stream()
                        .anyMatch(f -> f.getType().getAllInvolvedRawTypes().stream()
                                .anyMatch(involved -> involved.isEquivalentTo(type))))
                .map(JavaClass::getSimpleName)
                .sorted()
                .toList();
    }
}
