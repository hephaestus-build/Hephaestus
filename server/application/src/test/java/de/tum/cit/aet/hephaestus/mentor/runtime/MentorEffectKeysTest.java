package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** C6: each effect key is a delivery key derived from the question's source key, or from what a notice is about. */
@Tag("unit")
class MentorEffectKeysTest {
    private static final long WORKSPACE = 3;
    private static final long CONNECTION = 42;
    private static final long ACCOUNT = 7;
    private static final String MESSAGE = "1700000000.000100";
    private static final Binding BINDING = new Binding(WORKSPACE, CONNECTION, "T1");
    private static final Route ROUTE =
            new Route(Transport.SLACK, "T1", "D1", null, MESSAGE, WORKSPACE, CONNECTION, ACCOUNT, "U1");

    @Test
    void shouldDeriveEachSlackKeyFromTheQuestionsSourceKey() {
        String source = "slack:T1:D1:" + MESSAGE;

        assertThat(MentorEffectKeys.receiptKey(ROUTE))
                .isEqualTo(DeliveryKeys.key(DeliveryKeys.Kind.SLACK, WORKSPACE, "T1", "D1", "RECEIPT", source));
        assertThat(MentorEffectKeys.terminalKey(EffectKind.ANSWER, ROUTE))
                .isEqualTo(DeliveryKeys.key(DeliveryKeys.Kind.SLACK, WORKSPACE, "T1", "D1", source));
        assertThat(MentorEffectKeys.terminalKey(EffectKind.TERMINAL_FAILURE, ROUTE))
                .isEqualTo(DeliveryKeys.key(DeliveryKeys.Kind.SLACK, WORKSPACE, "T1", "D1", "FAILURE", source));
        assertThat(MentorEffectKeys.terminalKey(EffectKind.CONTINUATION, ROUTE))
                .isEqualTo(
                        DeliveryKeys.key(DeliveryKeys.Kind.SLACK, WORKSPACE, "T1", "D1", "CONTINUATION", source, "0"));
        assertThat(MentorEffectKeys.noticeKey(ACCOUNT, BINDING, "D1"))
                .isEqualTo(DeliveryKeys.key(DeliveryKeys.Kind.NOTIFY, WORKSPACE, "retention:7:42", "D1"));
        assertThat(MentorEffectKeys.unpromptedKey(notice("U1", "decision-1")))
                .isEqualTo(DeliveryKeys.key(
                        DeliveryKeys.Kind.NOTIFY, WORKSPACE, "unprompted:7:decision-1", "dm-user:T1:U1"));
    }

    @Test
    void shouldRefuseAnUnpromptedNoticeKeyThatDoesNotFitTheEffectKey() {
        assertThatIllegalArgumentException().isThrownBy(() -> notice("U1", ""));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> notice("U1", "k".repeat(MentorEffects.MAX_UNPROMPTED_KEY + 1)));
        assertThat(MentorEffects.slackTs(Instant.parse("2026-12-02T12:00:00.000042Z")))
                .isEqualTo("1796212800.000042");
    }

    private static MentorEffects.UnpromptedNotice notice(String nativeUser, String key) {
        Instant occurrence = Instant.parse("2026-12-02T12:00:00Z");
        return new MentorEffects.UnpromptedNotice(
                ACCOUNT, BINDING, nativeUser, key, occurrence, occurrence.plusSeconds(60));
    }
}
