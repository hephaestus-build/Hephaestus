package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class JournalCoverageTest {
    @Test
    void shouldGiveEveryKindARecoveryStep() {
        assertThat(RecoveryOrder.STEPS).containsExactlyInAnyOrder(PrivacyJournalKind.values());
    }
}
