package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a fact about a changed course end may name: a set carries both days, and a clear carries neither. */
class PrivacyJournalCourseEndReferencesTest extends BaseUnitTest {

    private static final PrivacyJournalKind KIND = PrivacyJournalKind.TEAM_COURSE_END_CHANGED;

    @Test
    void shouldAdmitASetWithBothDaysAndAClearWithNone() {
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        KIND,
                        Map.of(
                                "workspaceId",
                                3L,
                                "cleared",
                                false,
                                "courseEndsOnDay",
                                20_877L,
                                "keepUntilDay",
                                21_062L)))
                .doesNotThrowAnyException();
        assertThatCode(() -> PrivacyJournalReferences.validate(KIND, Map.of("workspaceId", 3L, "cleared", true)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAFactWhoseDaysDoNotMatchWhetherItClears() {
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L),
                Map.of("workspaceId", 3L, "cleared", false),
                Map.of("workspaceId", 3L, "cleared", false, "courseEndsOnDay", 20_877L),
                Map.of("workspaceId", 3L, "cleared", true, "courseEndsOnDay", 20_877L, "keepUntilDay", 21_062L),
                Map.of("workspaceId", 3L, "cleared", false, "courseEndsOnDay", 0L, "keepUntilDay", 21_062L),
                Map.of("workspaceId", 3L, "cleared", "false"),
                // Swapped days would end the work months early.
                Map.of("workspaceId", 3L, "cleared", false, "courseEndsOnDay", 21_062L, "keepUntilDay", 20_877L),
                Map.of("workspaceId", 3L, "cleared", false, "courseEndsOnDay", 20_877L, "keepUntilDay", 20_877L),
                Map.of("workspaceId", 3L, "cleared", false, "courseEndsOnDay", 1L, "keepUntilDay", 200L),
                Map.of(
                        "workspaceId",
                        3L,
                        "cleared",
                        false,
                        "courseEndsOnDay",
                        20_877L,
                        "keepUntilDay",
                        1_000_000_000_000_000L))) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, references))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldLogNoneOfTheDays() {
        assertThat(PrivacyJournalReferences.logTargetIds(Map.of(
                        "workspaceId", 3L, "cleared", false, "courseEndsOnDay", 20_877L, "keepUntilDay", 21_062L)))
                .containsOnlyKeys("workspaceId");
    }
}
