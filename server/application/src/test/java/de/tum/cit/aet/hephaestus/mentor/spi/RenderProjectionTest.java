package de.tum.cit.aet.hephaestus.mentor.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class RenderProjectionTest {
    private static final UUID ANSWER = UUID.randomUUID();
    private static final String TEXT = "Your review on #42 named the missing test for the retry path.";

    @Test
    void shouldDigestTheUtf8BytesAsLowercaseHexSha256() {
        assertThat(RenderProjection.Answer.digest("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(RenderProjection.Answer.digest("caf\u00e9"))
                .isEqualTo("850f7dc43910ff890f8879c0ed26fe697c93a067ad93a7d50f466a7028a9bf4e");
    }

    @Test
    void shouldDigestEqualTextAlike() {
        var copy = new String(TEXT.toCharArray());

        assertThat(RenderProjection.Answer.of(ANSWER, copy, false))
                .isEqualTo(RenderProjection.Answer.of(ANSWER, TEXT, false));
        assertThat(RenderProjection.Answer.digest(copy)).isEqualTo(RenderProjection.Answer.digest(TEXT));
    }

    @Test
    void shouldDigestEveryChangedByteDifferently() {
        var changed = List.of(
                TEXT + " ",
                " " + TEXT,
                TEXT.replace("#42", "#43"),
                TEXT + "\n",
                TEXT.replace(" ", "\u00a0"),
                TEXT.toUpperCase(Locale.ROOT));

        assertThat(changed)
                .extracting(RenderProjection.Answer::digest)
                .doesNotHaveDuplicates()
                .doesNotContain(RenderProjection.Answer.digest(TEXT));
    }

    @Test
    void shouldNotNormalizeUnicodeOrLineEndings() {
        String composed = "caf\u00e9";
        String decomposed = "cafe\u0301";

        assertThat(RenderProjection.Answer.digest(composed)).isNotEqualTo(RenderProjection.Answer.digest(decomposed));
        assertThat(RenderProjection.Answer.digest("a\r\nb")).isNotEqualTo(RenderProjection.Answer.digest("a\nb"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\ud800", "\ud800a", "a\udc00", "\udc00\ud800", "end\ud83d"})
    void shouldRefuseTextThatUtf8CannotEncodeLosslessly(String malformed) {
        assertThatIllegalArgumentException().isThrownBy(() -> RenderProjection.Answer.digest(malformed));
        assertThatIllegalArgumentException().isThrownBy(() -> RenderProjection.Answer.of(ANSWER, malformed, false));
    }

    @Test
    void shouldDigestASurrogatePairAsItsCodePoint() {
        String digest =
                RenderProjection.Answer.of(ANSWER, "Done \ud83d\ude80", false).textDigest();

        // The four UTF-8 bytes of U+1F680, not two replaced surrogates.
        assertThat(digest).isEqualTo("a49817e0216f67adfc4edc6e3074952009a3476a6d278edc85f7bf4026b806fb");
    }

    @Test
    void shouldKeepTheAnswerTextOutOfItsStringForm() {
        var answer = RenderProjection.Answer.of(ANSWER, TEXT, true);

        assertThat(answer.toString()).doesNotContain(TEXT);
        assertThat(answer.toString()).contains(ANSWER.toString(), answer.textDigest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\n\t"})
    void shouldRefuseAnAnswerWithoutText(String blank) {
        assertThatIllegalArgumentException().isThrownBy(() -> RenderProjection.Answer.of(ANSWER, blank, true));
    }

    @Test
    void shouldRefuseADigestOfOtherText() {
        String other = RenderProjection.Answer.digest(TEXT + ".");

        assertThatIllegalArgumentException().isThrownBy(() -> new RenderProjection.Answer(ANSWER, TEXT, other, false));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RenderProjection.Answer(
                        ANSWER, TEXT, RenderProjection.Answer.digest(TEXT).toUpperCase(Locale.ROOT), false));
    }

    @Test
    void shouldTellTwoAnswersWithTheSameTextApart() {
        var other = RenderProjection.Answer.of(UUID.randomUUID(), TEXT, false);

        assertThat(other).isNotEqualTo(RenderProjection.Answer.of(ANSWER, TEXT, false));
        assertThat(other.textDigest()).isEqualTo(RenderProjection.Answer.digest(TEXT));
    }

    @Test
    void shouldTellAnAnswerWithTheAppContinuationFromOneWithout() {
        var withButton = RenderProjection.Answer.of(ANSWER, TEXT, true);
        var without = RenderProjection.Answer.of(ANSWER, TEXT, false);

        assertThat(withButton).isNotEqualTo(without);
        assertThat(withButton.textDigest()).isEqualTo(without.textDigest());
        assertThat(withButton.kind()).isEqualTo(EffectKind.ANSWER);
    }

    @ParameterizedTest
    @EnumSource(
            value = EffectKind.class,
            names = {"RECEIPT", "RETENTION_NOTICE", "CONTINUATION", "TERMINAL_FAILURE"})
    void shouldRenderEveryOtherKindAsItsFixedCopy(EffectKind kind) {
        assertThat(new RenderProjection.FixedText(kind).kind()).isEqualTo(kind);
    }

    @ParameterizedTest
    @EnumSource(
            value = EffectKind.class,
            names = {"ANSWER", "RETRACT"})
    void shouldRefuseFixedCopyForAKindWithItsOwnShape(EffectKind kind) {
        assertThatIllegalArgumentException().isThrownBy(() -> new RenderProjection.FixedText(kind));
    }

    @Test
    void shouldRetractByTheOriginalsIdsWithOrWithoutItsReceipt() {
        var original = new EffectRef(UUID.randomUUID());
        var delivered =
                new RenderProjection.Retract(original, "marker", "1700000000.000200", RetractReason.QUESTION_DELETED);
        var readBack = new RenderProjection.Retract(original, "marker", null, RetractReason.QUESTION_DELETED);
        var erased = new RenderProjection.Retract(original, "marker", null, RetractReason.ERASURE);

        assertThat(delivered.kind()).isEqualTo(EffectKind.RETRACT);
        assertThat(readBack.originalProviderRef()).isNull();
        assertThat(List.of(delivered, readBack, erased)).doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void shouldRefuseARetractThatCannotFindItsPost(String blank) {
        var original = new EffectRef(UUID.randomUUID());

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RenderProjection.Retract(original, blank, null, RetractReason.ERASURE));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RenderProjection.Retract(original, "marker", blank, RetractReason.ERASURE));
    }

    @Test
    void shouldEndNoRequestWithARetract() {
        assertThat(EffectKind.RETRACT.terminal()).isFalse();
    }
}
