package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a fact about a changed default project end may name: a set carries both days, and a clear carries neither. */
class PrivacyJournalWorkEndReferencesTest extends BaseUnitTest {

    private static final PrivacyJournalKind KIND = PrivacyJournalKind.TEAM_WORK_END_CHANGED;

    @Test
    void shouldAdmitASetWithBothDaysAndAClearWithNone() {
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        KIND,
                        Map.of(
                                "workspaceId",
                                3L,
                                "endScope",
                                "WORKSPACE",
                                "cleared",
                                false,
                                "endsOnDay",
                                20_877L,
                                "keepUntilDay",
                                21_062L)))
                .doesNotThrowAnyException();
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        KIND, Map.of("workspaceId", 3L, "endScope", "WORKSPACE", "cleared", true)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAFactWhoseDaysDoNotMatchWhetherItClears() {
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L),
                Map.of("workspaceId", 3L, "endScope", "WORKSPACE", "cleared", false),
                Map.of("workspaceId", 3L, "endScope", "WORKSPACE", "cleared", false, "endsOnDay", 20_877L),
                Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        true,
                        "endsOnDay",
                        20_877L,
                        "keepUntilDay",
                        21_062L),
                Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        false,
                        "endsOnDay",
                        0L,
                        "keepUntilDay",
                        21_062L),
                Map.of("workspaceId", 3L, "endScope", "WORKSPACE", "cleared", "false"),
                // Swapped days would end the work months early.
                Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        false,
                        "endsOnDay",
                        21_062L,
                        "keepUntilDay",
                        20_877L),
                Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        false,
                        "endsOnDay",
                        20_877L,
                        "keepUntilDay",
                        20_877L),
                Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        false,
                        "endsOnDay",
                        1L,
                        "keepUntilDay",
                        200L),
                Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        false,
                        "endsOnDay",
                        20_877L,
                        "keepUntilDay",
                        1_000_000_000_000_000L))) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, references))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** Every fact states its scope. A team project's fact names its team, and a workspace's fact names none. */
    @Test
    void shouldRefuseAFactWithoutAScopeOrWithATeamThatDoesNotMatchItsScope() {
        UUID team = UUID.randomUUID();
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L, "cleared", true),
                Map.of("workspaceId", 3L, "endScope", "TEAM_PROJECT", "cleared", true),
                Map.of("workspaceId", 3L, "endScope", "TEAM_PROJECT", "teamId", "not-a-team", "cleared", true),
                Map.of("workspaceId", 3L, "endScope", "WORKSPACE", "teamId", team, "cleared", true),
                Map.of("workspaceId", 3L, "endScope", "MONITORED_CHANNELS", "cleared", true))) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, references))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** A team project's end, set or cleared, names its team; its days follow the same rules as a workspace's. */
    @Test
    void shouldAdmitATeamProjectFactWithItsTeam() {
        UUID team = UUID.randomUUID();
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        KIND, Map.of("workspaceId", 3L, "endScope", "TEAM_PROJECT", "teamId", team, "cleared", true)))
                .doesNotThrowAnyException();
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        KIND,
                        Map.of(
                                "workspaceId",
                                3L,
                                "endScope",
                                "TEAM_PROJECT",
                                "teamId",
                                team,
                                "cleared",
                                false,
                                "endsOnDay",
                                20_877L,
                                "keepUntilDay",
                                21_062L)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        KIND,
                        Map.of(
                                "workspaceId",
                                3L,
                                "endScope",
                                "TEAM_PROJECT",
                                "teamId",
                                team,
                                "cleared",
                                false,
                                "endsOnDay",
                                21_062L,
                                "keepUntilDay",
                                20_877L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(PrivacyJournalReferences.logTargetIds(
                        Map.of("workspaceId", 3L, "endScope", "TEAM_PROJECT", "teamId", team, "cleared", true)))
                .containsOnlyKeys("workspaceId", "teamId");
    }

    /** The longest keep period is 3660 days, so a keep-until can follow the end by up to 3661 days. */
    @Test
    void shouldAdmitTheLongestKeepPeriodAndRefuseOneDayMore() {
        assertThatCode(() -> PrivacyJournalReferences.validate(KIND, set(20_877L, 20_877L + 3_661L)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, set(20_877L, 20_877L + 3_662L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** The end lies in the range that a change accepts, 2000-01-01 to 2100-12-31. */
    @Test
    void shouldAdmitTheFirstAndLastEndOfTheRangeAndRefuseADayOutside() {
        long first = LocalDate.of(2000, 1, 1).toEpochDay();
        long last = LocalDate.of(2100, 12, 31).toEpochDay();
        assertThatCode(() -> PrivacyJournalReferences.validate(KIND, set(first, first + 1)))
                .doesNotThrowAnyException();
        assertThatCode(() -> PrivacyJournalReferences.validate(KIND, set(last, last + 1)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, set(first - 1, first)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, set(last + 1, last + 2)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Map<String, Object> set(long endsOnDay, long keepUntilDay) {
        return Map.of(
                "workspaceId",
                3L,
                "endScope",
                "WORKSPACE",
                "cleared",
                false,
                "endsOnDay",
                endsOnDay,
                "keepUntilDay",
                keepUntilDay);
    }

    @Test
    void shouldLogNoneOfTheDays() {
        assertThat(PrivacyJournalReferences.logTargetIds(Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        false,
                        "endsOnDay",
                        20_877L,
                        "keepUntilDay",
                        21_062L)))
                .containsOnlyKeys("workspaceId");
    }
}
