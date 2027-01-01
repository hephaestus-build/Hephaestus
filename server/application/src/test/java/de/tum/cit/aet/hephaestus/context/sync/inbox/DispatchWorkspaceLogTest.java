package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

@Tag("unit")
class DispatchWorkspaceLogTest {

    private @Nullable Map<String, String> previousMdc;

    @BeforeEach
    void saveContext() {
        previousMdc = MDC.getCopyOfContextMap();
        MDC.clear();
    }

    @AfterEach
    void restoreContext() {
        if (previousMdc == null) MDC.clear();
        else MDC.setContextMap(previousMdc);
    }

    @Test
    void shouldSetTheWorkspaceDuringDispatchAndRemoveItAfterwards() {
        MDC.put("traceId", "receiver-trace");

        String result = new DispatchWorkspaceLog(42L).call(() -> {
            assertThat(MDC.get("workspace.id")).isEqualTo("42");
            assertThat(MDC.get("traceId")).isEqualTo("receiver-trace");
            return "handled";
        });

        assertThat(result).isEqualTo("handled");
        assertThat(MDC.get("workspace.id")).isNull();
        assertThat(MDC.get("traceId")).isEqualTo("receiver-trace");
    }

    @Test
    void shouldRestoreTheOuterWorkspaceWhenANestedDispatchEnds() {
        MDC.put("workspace.id", "caller-workspace");
        var outer = new DispatchWorkspaceLog(42L);

        outer.call(() -> {
            new DispatchWorkspaceLog(73L).call(() -> {
                assertThat(MDC.get("workspace.id")).isEqualTo("73");
                return null;
            });
            assertThat(MDC.get("workspace.id")).isEqualTo("42");

            return null;
        });

        assertThat(MDC.get("workspace.id")).isEqualTo("caller-workspace");
    }

    @Test
    void shouldClearTheWorkspaceDuringInstallationDispatchAndRestoreItAfterwards() {
        MDC.put("workspace.id", "caller-workspace");

        new DispatchWorkspaceLog(null).call(() -> {
            assertThat(MDC.get("workspace.id")).isNull();
            return null;
        });

        assertThat(MDC.get("workspace.id")).isEqualTo("caller-workspace");
    }

    @Test
    void shouldRestoreTheWorkspaceWhenDispatchThrows() {
        MDC.put("workspace.id", "caller-workspace");

        assertThatThrownBy(() -> new DispatchWorkspaceLog(42L).call(() -> {
                    assertThat(MDC.get("workspace.id")).isEqualTo("42");
                    throw new IllegalStateException("handler failed");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(MDC.get("workspace.id")).isEqualTo("caller-workspace");
    }
}
