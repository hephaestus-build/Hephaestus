package de.tum.cit.aet.hephaestus.work.spi;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.EnumMap;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CapabilitiesTest extends BaseUnitTest {

    @Test
    void shouldRefuseACapabilityThatIsNeitherDeclaredNorExplained() {
        var missing = new EnumMap<>(CapabilitiesFixture.declaring(Set.of()).missing());
        missing.remove(Capability.MESSAGING);

        assertThatThrownBy(() -> new Capabilities(Set.of(), missing))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MESSAGING");
    }

    @Test
    void shouldRefuseAReasonForADeclaredCapability() {
        var missing = CapabilitiesFixture.declaring(Set.of()).missing();

        assertThatThrownBy(() -> new Capabilities(Set.of(Capability.MESSAGING), missing))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseABlankReason() {
        var missing = new EnumMap<>(CapabilitiesFixture.declaring(Set.of()).missing());
        missing.put(Capability.MESSAGING, " ");

        assertThatThrownBy(() -> new Capabilities(Set.of(), missing)).isInstanceOf(IllegalArgumentException.class);
    }
}
