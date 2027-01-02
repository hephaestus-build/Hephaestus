package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActivationCheck;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class ActivationChecksTest extends BaseUnitTest {

    private static final long CONNECTION = 42L;
    private static final long WORKSPACE = 5L;

    private final ActivationCheck github = check(IntegrationKind.GITHUB);
    private final ActivationCheck gitlab = check(IntegrationKind.GITLAB);
    private final ActivationChecks checks = new ActivationChecks(List.of(gitlab, github));

    @Test
    void shouldAskOnlyTheToolOfTheConnection() {
        doAnswer(call -> {
                    assertThat(OrganizationJobs.currentWorkspace()).contains(WORKSPACE);
                    return null;
                })
                .when(github)
                .check(WORKSPACE, CONNECTION);
        activated(IntegrationKind.GITHUB);
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();

        verify(github).check(WORKSPACE, CONNECTION);
        verify(gitlab, never()).check(anyLong(), anyLong());
    }

    @Test
    void shouldCompleteWhenTheToolHasNothingToReadAgain() {
        assertThatCode(() -> activated(IntegrationKind.SLACK)).doesNotThrowAnyException();
    }

    /** The registry delivers the event again only if the listener fails. */
    @Test
    void shouldFailWhenTheProviderDoesNotAnswer() {
        doThrow(new IllegalStateException("fixture")).when(github).check(WORKSPACE, CONNECTION);

        assertThatThrownBy(() -> activated(IntegrationKind.GITHUB)).isInstanceOf(IllegalStateException.class);
    }

    private void activated(IntegrationKind kind) {
        checks.on(new ConnectionLifecycleEvent.Activated(CONNECTION, WORKSPACE, kind));
    }

    private static ActivationCheck check(IntegrationKind kind) {
        ActivationCheck check = mock();
        when(check.kind()).thenReturn(kind);
        return check;
    }
}
