package de.tum.cit.aet.hephaestus.notifications.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WorkspaceAlertEmailPreparationTest extends BaseUnitTest {
    private final AccountMembershipQuery memberships = mock(AccountMembershipQuery.class);
    private final NotificationSubscriptionService subscriptions = mock(NotificationSubscriptionService.class);
    private final List<Object> published = new ArrayList<>();
    private final WorkspaceAlertEmailPreparation preparation =
            new WorkspaceAlertEmailPreparation(memberships, subscriptions, published::add);

    @ParameterizedTest
    @CsvSource({
        "CREDENTIAL_REFUSED,1",
        "CREDENTIAL_SHARED,1",
        "CREDENTIAL_EXPIRING,1",
        "PROVIDER_SUSPENDED,1",
        "PROVIDER_REFUSED,1",
        "WEBHOOK_UNAVAILABLE,1",
        "CREDENTIAL_UNREADABLE,0",
        "WEBHOOK_AT_OTHER_ADDRESS,0",
        "WEBHOOK_CONNECTION_ERROR,0",
        "WEBHOOK_HTTP_ERROR,0"
    })
    void shouldRequestAnEmailOnlyForAnAnnouncedProblem(ConnectionProblemType problem, int emails) {
        when(memberships.administratorAccountIds(7L)).thenReturn(List.of(42L));
        when(subscriptions.isEnabled(42L, NotificationSubscriptionKind.WORKSPACE_ALERTS))
                .thenReturn(true);

        preparation.on(new ConnectionProblemChangedEvent(
                3L, 7L, IntegrationKind.GITLAB, problem, false, 1L, Instant.parse("2026-11-10T14:05:00Z")));

        assertThat(published).hasSize(emails);
    }
}
