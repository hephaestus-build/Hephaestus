package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import java.util.Arrays;
import java.util.Objects;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The journal's kind constraint admits exactly the kinds that this release writes and reads. Each migration that adds a
 * kind lists every kind again, so one that drops a kind which another change added fails here, not when a writer
 * records that kind.
 */
@Tag("database")
class PrivacyJournalKindConstraintDatabaseTest {

    private static final Pattern KIND = Pattern.compile("'([A-Z_]+)'");

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldAdmitExactlyTheJournalKindsOfThisRelease(String context) {
        var database = NativePracticeFixture.database(context);

        String definition = Objects.requireNonNull(PracticeMigrationFixture.column(
                        database,
                        "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_privacy_journal_kind'")
                .getFirst());

        assertThat(KIND.matcher(definition).results().map(match -> match.group(1)))
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(PrivacyJournalKind.values())
                        .map(Enum::name)
                        .toList());
    }
}
