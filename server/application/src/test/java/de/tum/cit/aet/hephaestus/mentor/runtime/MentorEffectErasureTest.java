package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.RetractState;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome.Code;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** How the erasure reads one removal: the retract's own deadline decides when an open removal ends unconfirmed. */
@Tag("unit")
class MentorEffectErasureTest {
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant OPEN = NOW.plus(Duration.ofDays(3));
    private static final Instant PASSED = NOW.minusSeconds(1);

    @Test
    void shouldUseTheConfiguredClockForEveryRemovalInTheBatch() {
        var effects = mock(MentorEffects.class);
        var erasure = new MentorEffectErasure(
                effects,
                mock(MentorErasureLocks.class),
                mock(OwnerScope.class),
                mock(PlatformTransactionManager.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
        var due = new EffectRef(UUID.randomUUID());
        var later = new EffectRef(UUID.randomUUID());
        var originals = List.of(due, later);
        var atDeadline = mock(RetractState.class);
        when(atDeadline.getOriginalId()).thenReturn(due.effectId());
        when(atDeadline.getRetractDeadline()).thenReturn(NOW);
        var beforeDeadline = mock(RetractState.class);
        when(beforeDeadline.getOriginalId()).thenReturn(later.effectId());
        when(beforeDeadline.getRetractDeadline()).thenReturn(NOW.plusNanos(1));
        when(effects.retractStates(originals)).thenReturn(List.of(atDeadline, beforeDeadline));

        assertThat(erasure.of(originals))
                .containsEntry(due, new RetractOutcome(Code.UNCONFIRMED, null))
                .containsEntry(later, new RetractOutcome(Code.PENDING, null));
    }

    @Test
    void shouldBePendingUntilTheRetractsDeadlineAndUnconfirmedAfterIt() {
        assertThat(outcome(null, null, null, OPEN)).isEqualTo(new RetractOutcome(Code.PENDING, null));
        assertThat(outcome(null, "UNCONFIRMED", null, OPEN)).isEqualTo(new RetractOutcome(Code.PENDING, null));
        assertThat(outcome(null, null, null, PASSED)).isEqualTo(new RetractOutcome(Code.UNCONFIRMED, null));
        assertThat(outcome(null, "UNCONFIRMED", null, PASSED)).isEqualTo(new RetractOutcome(Code.UNCONFIRMED, null));
        assertThat(outcome(null, "EXPIRED", null, PASSED)).isEqualTo(new RetractOutcome(Code.UNCONFIRMED, null));
    }

    @Test
    void shouldCountADeleteAndAnAbsentPostAsRemovedAndKeepAnyOtherRefusalsCode() {
        assertThat(outcome("DELIVERED", "DELIVERED", null, OPEN)).isEqualTo(new RetractOutcome(Code.DELIVERED, null));
        assertThat(outcome("DELIVERED", "REFUSED", "ABSENT", OPEN)).isEqualTo(new RetractOutcome(Code.ABSENT, null));
        assertThat(outcome("DELIVERED", "REFUSED", "missing_scope", OPEN))
                .isEqualTo(new RetractOutcome(Code.REFUSED, "missing_scope"));
    }

    @Test
    void shouldCountAPostThatWasNeverSentAsAbsentAndOneThatMayHaveBeenAsPendingUntilItsRetractExists() {
        assertThat(outcome("REFUSED", null, null, null)).isEqualTo(new RetractOutcome(Code.ABSENT, null));
        assertThat(outcome("EXPIRED", null, null, null)).isEqualTo(new RetractOutcome(Code.ABSENT, null));
        assertThat(outcome("DELIVERED", null, null, null)).isEqualTo(new RetractOutcome(Code.PENDING, null));
        assertThat(outcome(null, null, null, null)).isEqualTo(new RetractOutcome(Code.PENDING, null));
    }

    private static RetractOutcome outcome(
            @Nullable String original, @Nullable String retract, @Nullable String refusal, @Nullable Instant deadline) {
        return MentorEffectErasure.outcome(new State(original, retract, refusal, deadline), NOW);
    }

    private record State(
            @Nullable String originalOutcome,
            @Nullable String retractOutcome,
            @Nullable String retractRefusal,
            @Nullable Instant retractDeadline)
            implements RetractState {
        @Override
        public UUID getOriginalId() {
            return UUID.randomUUID();
        }

        @Override
        public @Nullable String getOriginalOutcome() {
            return originalOutcome;
        }

        @Override
        public @Nullable String getProviderRef() {
            return null;
        }

        @Override
        public String getRouteTeam() {
            return "T1";
        }

        @Override
        public String getRouteChannel() {
            return "D1";
        }

        @Override
        public String getRouteSourceTs() {
            return "1700000000.000100";
        }

        @Override
        public @Nullable String getRouteOutboundParent() {
            return null;
        }

        @Override
        public @Nullable String getRetractOutcome() {
            return retractOutcome;
        }

        @Override
        public @Nullable String getRetractRefusal() {
            return retractRefusal;
        }

        @Override
        public @Nullable Instant getRetractDeadline() {
            return retractDeadline;
        }
    }
}
