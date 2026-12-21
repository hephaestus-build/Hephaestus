package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** An owner sets the erasure date of a closed workspace; a reopening or the owner's cancellation clears it. */
class WorkspaceErasureDateTest extends BaseUnitTest {

    private static final Instant CONFIRMED = Instant.parse("2026-12-21T10:00:00Z");

    @Test
    void shouldBeDueThirtyDaysAfterTheOwnerConfirmsWhenTheWorkspaceIsClosed() {
        Workspace workspace = closed();

        assertThat(workspace.scheduleErasure(CONFIRMED)).isTrue();
        assertThat(workspace.scheduleErasure(CONFIRMED.plus(Duration.ofDays(3))))
                .as("a repeated confirmation keeps the first date")
                .isFalse();

        Instant date = CONFIRMED.plus(Duration.ofDays(30));
        assertThat(workspace.getEraseAfter()).isEqualTo(date);
        assertThat(workspace.dueForErasure(date.minusSeconds(1))).isFalse();
        assertThat(workspace.dueForErasure(date)).isTrue();
    }

    @Test
    void shouldClearTheErasureDateWhenTheWorkspaceReopens() {
        Workspace workspace = closed();
        workspace.scheduleErasure(CONFIRMED);

        workspace.reopen();

        assertThat(workspace.getEraseAfter()).isNull();
        assertThat(workspace.dueForErasure(CONFIRMED.plus(Duration.ofDays(31)))).isFalse();
    }

    @Test
    void shouldClearTheErasureDateWhenTheOwnerCancelsIt() {
        Workspace workspace = closed();
        workspace.scheduleErasure(CONFIRMED);

        assertThat(workspace.cancelErasure()).isTrue();
        assertThat(workspace.cancelErasure()).isFalse();

        assertThat(workspace.getEraseAfter()).isNull();
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldRefuseAnErasureDateWhenTheWorkspaceIsNotClosed() {
        Workspace workspace = new Workspace();

        assertThatThrownBy(() -> workspace.scheduleErasure(CONFIRMED))
                .isInstanceOf(WorkspaceLifecycleViolationException.class);
        assertThat(workspace.getEraseAfter()).isNull();
    }

    private static Workspace closed() {
        Workspace workspace = new Workspace();
        workspace.close();
        return workspace;
    }
}
