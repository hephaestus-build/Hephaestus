package de.tum.cit.aet.hephaestus.agentruns.sandbox.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class SandboxSpecTest extends BaseUnitTest {

    @Test
    void shouldRequireAGatewayCredential() {
        assertThatThrownBy(() -> spec(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Gateway credential required");
    }

    @Test
    void shouldAcceptValidSpec() {
        var spec = spec("token");
        assertThat(spec.jobId()).isNotNull();
        assertThat(spec.command()).isEmpty();
        assertThat(spec.environment()).isEmpty();
        assertThat(spec.inputFiles()).isEmpty();
        assertThat(spec.workDeadline()).isNull();
    }

    private static SandboxSpec spec(String token) {
        return new SandboxSpec(
                UUID.randomUUID(),
                null,
                List.of(),
                Map.of(),
                token,
                new ResourceLimits(Duration.ofMinutes(10)),
                null,
                Map.of(),
                Map.of(),
                Map.of());
    }

    @Nested
    class ResourceLimitsValidation {

        @Test
        void shouldRejectNullMaxRuntime() {
            assertThatNullPointerException()
                    .isThrownBy(() -> new ResourceLimits(null))
                    .withMessageContaining("maxRuntime");
        }

        @Test
        void shouldRejectZeroMaxRuntime() {
            assertThatThrownBy(() -> new ResourceLimits(Duration.ZERO))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("maxRuntime");
        }

        @Test
        void shouldRejectExcessiveRuntime() {
            assertThatThrownBy(() -> new ResourceLimits(ResourceLimits.MAX_RUNTIME.plusSeconds(1)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("exceeds maximum");
        }

        @Test
        void shouldAcceptAtMaximumBounds() {
            var limits = new ResourceLimits(ResourceLimits.MAX_RUNTIME);
            assertThat(limits.maxRuntime()).isEqualTo(ResourceLimits.MAX_RUNTIME);
        }
    }
}
