package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.EffectOwner;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

/** What the proof reads and records for one effect, with its stores as test doubles. */
@Tag("unit")
class MentorEffectProofsTest {
    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private static final long ACCOUNT = 7;
    private static final long WORKSPACE = 3;
    private static final long CONNECTION = 42;

    private final MentorEffectRepository effects = mock(MentorEffectRepository.class);
    private final MentorEffects writer = mock(MentorEffects.class);
    private final MentorAuthorization authorization = mock(MentorAuthorization.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<MentorEvidenceBasis> bases = mock(ObjectProvider.class);

    private final MentorEffectProofs proofs = new MentorEffectProofs(
            effects,
            writer,
            mock(MentorAttemptRepository.class),
            mock(AgentActions.class),
            mock(OwnerScope.class),
            authorization,
            bases,
            Clock.fixed(NOW, ZoneOffset.UTC),
            mock(PlatformTransactionManager.class),
            new SimpleMeterRegistry());

    /**
     * Intake keys the person's notice by the binding and the DM, and the answer's route holds both. The audience names
     * another connection and container, so a key built from it would find no notice.
     */
    @Test
    void shouldReadTheNoticeUnderTheRouteKeyWhenTheAudienceNamesAnotherConnection() {
        var ref = new EffectRef(UUID.randomUUID());
        var answer = answer(ref.effectId());
        stubOwner(ref.effectId(), answer);
        String key = MentorEffectKeys.noticeKey(ACCOUNT, new Binding(WORKSPACE, CONNECTION, "T1"), "D1");
        when(effects.shareNotice(anyLong(), anyString())).thenReturn(Optional.empty());
        when(effects.shareNotice(ACCOUNT, key)).thenReturn(Optional.of("DELIVERED"));
        when(authorization.recheck(any(), any())).thenReturn(MentorAuthorization.Recheck.CURRENT);

        var proof = proofs.check(ref, new ProviderObservation(ref, "route-1", "U1", Set.of("U1"), 5, NOW));

        // The notice passes, so the proof goes on to the answer's basis, which this effect lacks.
        assertThat(proof).isEqualTo(new Proof.Refused(ProofRefusal.BASIS_INVALID));
        verify(effects).shareNotice(ACCOUNT, key);
    }

    /** A restore check proved that the post is in Slack: it is a delivery, so a notice does not re-arm. */
    @Test
    void shouldSettleDeliveredWithThePostTimestampAndNotReArmWhenARestoreFindsThePost() {
        UUID action = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var owner = mock(EffectOwner.class);
        when(owner.getOwnerKind()).thenReturn(OwnerKind.PERSONAL.name());
        when(owner.getAccountId()).thenReturn(ACCOUNT);
        when(effects.ownerOfAction(action)).thenReturn(Optional.of(owner));
        var notice = mock(MentorEffect.class);
        when(notice.getId()).thenReturn(id);
        when(notice.getKind()).thenReturn(EffectKind.RETENTION_NOTICE);
        when(effects.lockByAction(action, OwnerKind.PERSONAL.name())).thenReturn(Optional.of(notice));
        when(effects.settle(id, OwnerKind.PERSONAL.name(), "DELIVERED", "1700000000.000200", null))
                .thenReturn(1);

        proofs.settleAction(action, new EffectOutcome.FoundOnRestore("1700000000.000200"));

        verify(effects).settle(id, OwnerKind.PERSONAL.name(), "DELIVERED", "1700000000.000200", null);
        verify(writer, never()).rearmNotice(any());
    }

    private void stubOwner(UUID effectId, MentorEffect effect) {
        var owner = mock(EffectOwner.class);
        when(owner.getOwnerKind()).thenReturn(OwnerKind.PERSONAL.name());
        when(owner.getAccountId()).thenReturn(ACCOUNT);
        when(effects.ownerOf(effectId)).thenReturn(Optional.of(owner));
        when(effects.effectOf(effectId, OwnerKind.PERSONAL.name())).thenReturn(Optional.of(effect));
        when(effects.shareEffect(effectId, OwnerKind.PERSONAL.name())).thenReturn(Optional.of(effect));
    }

    private static MentorEffect answer(UUID id) {
        var effect = mock(MentorEffect.class);
        when(effect.getId()).thenReturn(id);
        when(effect.getKind()).thenReturn(EffectKind.ANSWER);
        when(effect.getAccountId()).thenReturn(ACCOUNT);
        when(effect.getWorkspaceId()).thenReturn(WORKSPACE);
        when(effect.getDeadline()).thenReturn(NOW.plusSeconds(600));
        when(effect.getRouteFingerprint()).thenReturn("route-1");
        when(effect.getScopeReaderEpoch()).thenReturn(5L);
        when(effect.getRouteNativeAskerId()).thenReturn("U1");
        when(effect.getRouteConnectionId()).thenReturn(CONNECTION);
        when(effect.getRouteTeamId()).thenReturn("T1");
        when(effect.getRouteChannelId()).thenReturn("D1");
        when(effect.getAudienceTransport()).thenReturn(Transport.SLACK);
        when(effect.getAudienceConnectionId()).thenReturn(CONNECTION + 1);
        when(effect.getAudienceContainerId()).thenReturn("C-other");
        when(effect.getScopeAuthority()).thenReturn("PERSONAL");
        return effect;
    }
}
