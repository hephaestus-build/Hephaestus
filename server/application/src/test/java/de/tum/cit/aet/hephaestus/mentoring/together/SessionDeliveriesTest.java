package de.tum.cit.aet.hephaestus.mentoring.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderVersion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SessionDeliveriesTest {
    @Test
    void theSameCauseRaisesOneNumberAndCannotChangeTheAnswerOnRetry() {
        var events = new ArrayList<Object>();
        var numbers = mock(ItemNumberRepository.class);
        var news = mock(ItemNewsRepository.class);
        var number = mock(ItemNumber.class);
        when(numbers.lock(1, 11)).thenReturn(Optional.of(number));
        when(number.getItemId()).thenReturn(11L);
        when(number.getWorkspaceId()).thenReturn(1L);
        when(number.raise()).thenReturn(1L);
        var saved = new ArrayList<ItemNews>();
        when(news.save(any())).thenAnswer(call -> {
            ItemNews row = call.getArgument(0);
            saved.add(row);
            return row;
        });
        when(news.observed(1, 11, "inbox:1")).thenAnswer(call -> saved.stream().findFirst());
        var plans = new PlanLock(
                mock(), mock(), numbers, news, mock(), mock(), mock(), mock(), mock(), mock(), events::add);
        var wake = SessionWoken.from(1, "shared:11", "inbox:1", Instant.EPOCH, true);
        var finding = new Finding("check", "finding", new ProviderVersion("rev"));
        var input = new SessionDeliveries.Input(
                2,
                new ProviderVersion("rev"),
                Effect.RECHECK,
                new MessageId("review:2"),
                new MessageId("review:1"),
                "1",
                null,
                List.of(finding));
        for (int repeat = 0; repeat < 2; repeat++)
            plans.lock(1, 11).observed(wake, input, "question", List.of(), Stops.ONCE);
        assertThat(events).containsExactly(wake);
        assertThat(saved).singleElement().extracting(ItemNews::getDelivery).isEqualTo(input);
        assertThatThrownBy(() -> plans.lock(1, 11)
                        .observed(
                                wake,
                                new SessionDeliveries.Input(
                                        2,
                                        new ProviderVersion("other"),
                                        Effect.TURN,
                                        new MessageId("review:3"),
                                        new MessageId("review:1"),
                                        "1",
                                        null,
                                        List.of()),
                                "question",
                                List.of(),
                                Stops.ONCE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("same cause with different content");
        assertThat(SessionWoken.from(2, "shared:11", "inbox:1", Instant.EPOCH, true)
                        .id())
                .isNotEqualTo(wake.id());
    }
}
