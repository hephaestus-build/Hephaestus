package de.tum.cit.aet.hephaestus.mentor.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("unit")
class EffectIntentTest {
    private static final Route ROUTE = new Route(Transport.SLACK, "T1", "D1", null, "100.000001", 7L, 42L, 9L, "U1");
    private static final RequestRef REQUEST = new RequestRef(UUID.randomUUID(), 1);
    private static final BasisRef BASIS = new BasisRef(UUID.randomUUID());

    @ParameterizedTest
    @EnumSource(
            value = EffectKind.class,
            names = {"RECEIPT", "ANSWER", "CONTINUATION", "TERMINAL_FAILURE"})
    void shouldRefuseARequestEffectWithoutItsRequest(EffectKind kind) {
        assertThatIllegalArgumentException().isThrownBy(() -> intent(kind, null, BASIS));
        assertThat(intent(kind, REQUEST, BASIS).request()).isEqualTo(REQUEST);
    }

    @ParameterizedTest
    @EnumSource(
            value = EffectKind.class,
            names = {"RETENTION_NOTICE", "UNPROMPTED_NOTICE"})
    void shouldAdmitANoticeWithoutARequest(EffectKind kind) {
        assertThat(intent(kind, null, null).request()).isNull();
    }

    /** A retract has its original's request: one when it removes a request's effect, none when it removes a notice. */
    @Test
    void shouldAdmitARetractWithItsOriginalsRequestOrNone() {
        assertThat(intent(EffectKind.RETRACT, REQUEST, null).request()).isEqualTo(REQUEST);
        assertThat(intent(EffectKind.RETRACT, null, null).request()).isNull();
    }

    @Test
    void shouldRefuseAnAnswerWithoutItsBasis() {
        assertThatIllegalArgumentException().isThrownBy(() -> intent(EffectKind.ANSWER, REQUEST, null));
    }

    @ParameterizedTest
    @EnumSource(
            value = EffectKind.class,
            names = {"RECEIPT", "CONTINUATION", "TERMINAL_FAILURE", "RETRACT"})
    void shouldAdmitEveryKindButAnAnswerWithoutABasis(EffectKind kind) {
        assertThat(intent(kind, REQUEST, null).basis()).isNull();
    }

    private static EffectIntent intent(EffectKind kind, @Nullable RequestRef request, @Nullable BasisRef basis) {
        return new EffectIntent(
                new EffectRef(UUID.randomUUID()),
                "request:" + REQUEST.requestId() + ":" + kind,
                kind,
                request,
                new Audience(Transport.SLACK, 42L, "D1", null),
                ROUTE,
                new ScopeStamp(9L, 0L, 5L, 0L, new AuthorityScope.Slack(7L, 42L, 0L, "U1")),
                basis,
                Instant.parse("2026-11-30T12:00:00Z"),
                "opaque");
    }
}
