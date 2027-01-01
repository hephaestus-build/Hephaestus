package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CredentialObservationsTest extends BaseUnitTest {

    private final ConnectionProblemRecorder problems = mock(ConnectionProblemRecorder.class);
    private final Runnable recorded = mock(Runnable.class);

    @Test
    void shouldRecordTheAnswerOnItsExecutorAndRunTheRestAfterIt() {
        List<Runnable> handedOver = new ArrayList<>();

        new CredentialObservations(problems, handedOver::add)
                .observe(IntegrationKind.SLACK, 17L, "stored", true, recorded);

        verifyNoInteractions(problems, recorded);
        handedOver.forEach(Runnable::run);
        var order = inOrder(problems, recorded);
        order.verify(problems).observeCredential(IntegrationKind.SLACK, 17L, "stored", true);
        order.verify(recorded).run();
    }

    @Test
    void shouldNotRunTheRestWhenTheAnswerCannotBeRecorded() {
        doThrow(new IllegalStateException("no database"))
                .when(problems)
                .observeCredential(IntegrationKind.SLACK, 17L, "stored", true);

        assertThatCode(() -> new CredentialObservations(problems, Runnable::run)
                        .observe(IntegrationKind.SLACK, 17L, "stored", true, recorded))
                .doesNotThrowAnyException();

        verify(problems).observeCredential(IntegrationKind.SLACK, 17L, "stored", true);
        verifyNoInteractions(recorded);
    }
}
