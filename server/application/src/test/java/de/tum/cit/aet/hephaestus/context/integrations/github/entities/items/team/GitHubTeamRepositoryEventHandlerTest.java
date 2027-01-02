package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.dto.GitHubTeamEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The repository-tier {@code team} handler exists solely to stop {@code added_to_repository} /
 * {@code removed_from_repository} deliveries — which the deriver keys to {@code repository.team} because
 * they carry a repository object — from being silently ACK-dropped. This locks down its routing key and
 * that it reuses the shared team dispatch rather than forking the logic.
 */
class GitHubTeamRepositoryEventHandlerTest extends BaseUnitTest {

    // As spring.jackson in application.yml configures the mapper that reads provider payloads.
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    @Mock
    private GitHubTeamEventHandler delegate;

    @Test
    void registersUnderRepositoryTeamKey() {
        GitHubTeamRepositoryEventHandler handler = new GitHubTeamRepositoryEventHandler(delegate);

        assertThat(new EventTypeKey(
                        IntegrationKind.fromName(handler.tool().toUpperCase(Locale.ROOT)), handler.eventName()))
                .isEqualTo(new EventTypeKey(IntegrationKind.GITHUB, "repository.team"));
    }

    @Test
    void delegatesToSharedTeamDispatch() throws Exception {
        GitHubTeamRepositoryEventHandler handler = new GitHubTeamRepositoryEventHandler(delegate);
        GitHubTeamEventDTO event = JSON.readValue(
                "{\"action\":\"added_to_repository\",\"team\":{\"id\":1,\"name\":\"core\",\"permission\":\"push\"},"
                        + "\"organization\":{\"login\":\"acme\"},\"repository\":{\"id\":9,\"full_name\":\"acme/widgets\"}}",
                GitHubTeamEventDTO.class);

        var delivery = new Event(handler.tool(), handler.eventName(), 42L, Instant.EPOCH, "", null, 5L);
        handler.handlePayload(delivery, event, EventSteps.untracked());

        verify(delegate).dispatchTeamEvent(same(delivery), eq(event), any());
    }
}
