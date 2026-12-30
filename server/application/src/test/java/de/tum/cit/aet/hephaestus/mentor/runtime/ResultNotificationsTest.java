package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.spi.AcceptedResultAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ResultNotificationsTest {
    @Test
    void shouldRetryAnUnacknowledgedResultWithItsOriginalKeyAndStopOnRevocation() {
        var access = mock(AcceptedResultAccess.class);
        var client = mock(RuntimeClient.class);
        var listener = new ResultNotifications(mock(MentorAbsorption.class), access, client);
        var event = new ResultAccepted(7, UUID.randomUUID(), UUID.randomUUID(), 4);
        var key = event.resultId() + "/4";
        var receipt = Optional.of(new AcceptedResultAccess.Receipt(Instant.EPOCH, "BOARD", UUID.randomUUID()));
        when(access.current(event)).thenReturn(receipt).thenReturn(receipt).thenReturn(Optional.empty());
        var json = JsonMapper.builder().build();
        when(client.result(eq(7L), eq(4L), eq("BOARD"), eq(key), ArgumentMatchers.any(JsonNode.class)))
                .thenReturn(json.readTree("{\"ok\":false}"))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"position\":1}}"));
        assertThatThrownBy(() -> listener.accepted(event)).isInstanceOf(IllegalStateException.class);
        listener.accepted(event);
        listener.accepted(event);
        var body = ArgumentCaptor.forClass(JsonNode.class);
        verify(client, times(2)).result(eq(7L), eq(4L), eq("BOARD"), eq(key), body.capture());
        verifyNoMoreInteractions(client);
        assertThat(body.getAllValues().getFirst()).isEqualTo(body.getValue());
        assertThat(body.getValue().path("cause").path("id").asString()).isEqualTo(key);
        assertThat(body.getValue().path("event").path("result").asString())
                .isEqualTo(event.resultId().toString());
    }
}
