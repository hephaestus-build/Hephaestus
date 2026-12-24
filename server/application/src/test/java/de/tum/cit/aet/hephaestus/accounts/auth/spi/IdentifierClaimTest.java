package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class IdentifierClaimTest extends BaseUnitTest {

    @Test
    void shouldTrimAndLowercaseOnlyAsciiLetters() {
        assertThat(IdentifierClaim.normalize(" ZZ00AAA ")).contains("zz00aaa");
        assertThat(IdentifierClaim.normalize("ÄZ-1")).contains("Äz-1");
    }

    @Test
    void shouldTakeAMalformedValueAsAbsent() {
        assertThat(IdentifierClaim.normalize(null)).isEmpty();
        Map.of(
                        "empty", "",
                        "blank", "   ",
                        "a space inside", "zz00 aaa",
                        "a no-break space inside", "zz00\u00a0aaa",
                        "a control character", "zz00\u0001aaa",
                        "half of a surrogate pair", "zz00\ud800aaa")
                .forEach((name, raw) ->
                        assertThat(IdentifierClaim.normalize(raw)).as(name).isEmpty());
    }

    @Test
    void shouldTakeAtMostSixtyFourCharacters() {
        String outsideTheBasicPlane = "\ud83d\ude00";

        assertThat(IdentifierClaim.normalize(outsideTheBasicPlane.repeat(64))).isPresent();
        assertThat(IdentifierClaim.normalize(outsideTheBasicPlane.repeat(65))).isEmpty();
        assertThat(IdentifierClaim.normalize("z".repeat(65))).isEmpty();
    }
}
