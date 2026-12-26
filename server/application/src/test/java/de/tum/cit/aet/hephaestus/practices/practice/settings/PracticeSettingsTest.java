package de.tum.cit.aet.hephaestus.practices.practice.settings;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PracticeSettingsTest extends BaseUnitTest {

    /** A dash is a mode that nobody chose, or a value that the change does not name. */
    @ParameterizedTest(name = "{0} {1} + reset={2} mode={3} copy={4} = {5} {6}")
    @CsvSource(
            nullValues = "-",
            value = {
                // A mode alone never turns the copy on, and keeps a copy that is on.
                "-,          false, false, ON_REQUEST, -,     ON_REQUEST, false",
                "AUTOMATIC,  true,  false, OFF,        -,     OFF,        true",
                // The copy follows a stored mode, so turning it on stores the one that was in force.
                "-,          false, false, -,          true,  AUTOMATIC,  true",
                "ON_REQUEST, false, false, -,          true,  ON_REQUEST, true",
                "AUTOMATIC,  true,  false, -,          false, AUTOMATIC,  false",
                "-,          false, false, -,          false, -,          false",
                // Without a default nothing posts on the work.
                "AUTOMATIC,  true,  true,  -,          -,     -,          false",
                "AUTOMATIC,  true,  true,  ON_REQUEST, -,     ON_REQUEST, false",
                "ON_REQUEST, false, true,  -,          true,  AUTOMATIC,  true",
                "ON_REQUEST, true,  false, -,          -,     ON_REQUEST, true"
            })
    void shouldApplyAChangeToTheStoredDefault(
            @Nullable FeedbackMode storedMode,
            boolean storedCopy,
            boolean reset,
            @Nullable FeedbackMode mode,
            @Nullable Boolean copy,
            @Nullable FeedbackMode expectedMode,
            boolean expectedCopy) {
        var settings = new PracticeSettings(1);
        settings.changeDefault(false, storedMode, storedCopy ? true : null);

        settings.changeDefault(reset, mode, copy);

        assertThat(settings.getDefaultFeedbackMode()).isEqualTo(expectedMode);
        assertThat(settings.isWorkCopyEnabled()).isEqualTo(expectedCopy);
    }
}
