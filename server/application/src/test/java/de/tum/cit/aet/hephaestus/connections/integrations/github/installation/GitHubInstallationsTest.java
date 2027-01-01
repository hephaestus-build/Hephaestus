package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class GitHubInstallationsTest {
    private final GitHubInstallationRepository rows = mock();
    private final GitHubInstallations installations = new GitHubInstallations(
            rows, mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock());

    @Test
    void unsolicitedPersonalInstallationWaitsWithoutStoringTheAccount() {
        installations.pending(12, 4L, "writer", GitHubAccountType.USER);
        var order = inOrder(rows);
        order.verify(rows).lock(12);
        order.verify(rows).organization(12);
        order.verify(rows).recordPending(12, null, null, "USER");
        verifyNoMoreInteractions(rows);
    }

    @Test
    void webhookAfterTheSetupReturnCannotReopenTheDecision() {
        when(rows.organization(12)).thenReturn(Optional.of(3L));
        installations.pending(12, 4L, "course", GitHubAccountType.ORGANIZATION);
        verify(rows).lock(12);
        verify(rows).organization(12);
        verifyNoMoreInteractions(rows);
    }

    @Test
    void aDifferentInstallationAbortsTheBindingTransaction() {
        assertThatThrownBy(() -> installations.recordBound(12, 4L, GitHubAccountType.ORGANIZATION, 7))
                .isInstanceOf(IllegalStateException.class);
        verify(rows).recordBound(12, 4L, "ORGANIZATION", 7);
    }
}
