package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class FigmaConnectionCheckTest extends BaseUnitTest {
    private final ConnectionClients clients = mock(ConnectionClients.class);
    private final FigmaConnectionCheck check = new FigmaConnectionCheck(clients);

    @Test
    void shouldReportAcceptedAccessWithoutAClaimAboutItsPermissions() {
        assertThat(check.check(1, 2)).isEqualTo(new Answer.Known(ConnectionCheckDTO.undescribed()));
    }

    @Test
    void shouldReportRefusalOnlyWhenFigmaRefuses() {
        when(clients.open(new Receiver(1, 2)))
                .thenThrow(new FigmaApi.Failure(Reason.REFUSED))
                .thenThrow(new FigmaApi.Failure(Reason.UNAVAILABLE))
                .thenThrow(new SecurityException("The token was not renewed"))
                .thenThrow(new ThrottleException(Instant.MAX));
        assertThat(check.check(1, 2)).isEqualTo(new Answer.Known(ConnectionCheckDTO.refused()));
        assertThat(check.check(1, 2)).isInstanceOf(Answer.Unknown.class);
        assertThat(check.check(1, 2)).isInstanceOf(Answer.Unknown.class);
        assertThat(check.check(1, 2))
                .isInstanceOfSatisfying(
                        Answer.Unknown.class,
                        unknown -> assertThat(unknown.why().limit()).isNotNull());
    }
}
