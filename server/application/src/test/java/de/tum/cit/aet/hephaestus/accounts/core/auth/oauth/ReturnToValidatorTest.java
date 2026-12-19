package de.tum.cit.aet.hephaestus.accounts.core.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReturnToValidatorTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "//evil.com", // protocol-relative → external
                "///evil.com",
                "/\\evil.com", // backslash the browser may treat as protocol-relative
                "https://evil.com", // absolute URL
                "http://evil.com",
                "HTTPS://evil.com",
                "javascript:alert(1)",
                "JavaScript:alert(1)",
                "data:text/html,<script>alert(1)</script>",
                "vbscript:msgbox(1)",
                "file:///etc/passwd",
                "evil.com", // no leading slash
                "\\\\evil.com", // UNC-style
                "//", // EXACTLY two chars: the protocol-relative guard must fire at length == 2, not only > 2
                "/\\", // two chars, backslash second char (browser may treat as protocol-relative)
            })
    void rejectsUnsafeReturnTo(String unsafe) {
        assertThat(ReturnToValidator.safeOrFallback(unsafe)).isEqualTo("/");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/",
                "/dashboard",
                "/workspaces/acme/settings",
                "/path?q=1&b=2",
                "/path#frag",
                "/search?q=hello world", // a bare space (0x20) is allowed — only chars BELOW 0x20 are control
            })
    void acceptsSafeRelativePaths(String safe) {
        assertThat(ReturnToValidator.safeOrFallback(safe)).isEqualTo(safe);
    }

    @Test
    void rejectsControlCharacters() {
        assertThat(ReturnToValidator.safeOrFallback("/path\r\nSet-Cookie: x=y")).isEqualTo("/");
        assertThat(ReturnToValidator.safeOrFallback("/pa\tth")).isEqualTo("/");
        assertThat(ReturnToValidator.safeOrFallback("/pa\u0000th")).isEqualTo("/");
        assertThat(ReturnToValidator.safeOrFallback("/pa\u007Fth")).isEqualTo("/");
    }

    @Test
    void nullAndBlankFallBackToRoot() {
        assertThat(ReturnToValidator.safeOrFallback(null)).isEqualTo("/");
        assertThat(ReturnToValidator.safeOrFallback("")).isEqualTo("/");
        assertThat(ReturnToValidator.safeOrFallback("   ")).isEqualTo("/");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/%2f%2fevil.com", // encoded // → protocol-relative after decode
                "/%2F%2Fevil.com", // upper-case hex
                "/%252f%252fevil.com", // double-encoded // (resolved within the bounded decode passes)
                "/%2525252f%2525252fevil.com", // remains encoded after the decode limit
                "/%5cevil.com", // encoded backslash
                "/%5Cevil.com",
                "/%09/evil", // encoded TAB → control char
                "/foo%0abar", // encoded LF → control char (header/log injection)
                "/foo%00bar", // encoded NUL → control char
            })
    void rejectsPercentEncodedSmuggling(String encoded) {
        assertThat(ReturnToValidator.safeOrFallback(encoded)).isEqualTo("/");
    }

    @Test
    void preservesLegitimatelyEncodedQueryVerbatimWhenSafe() {
        assertThat(ReturnToValidator.safeOrFallback("/search?q=a%26b")).isEqualTo("/search?q=a%26b");
    }

    @Test
    void malformedPercentEncodingFallsBackToRoot() {
        assertThat(ReturnToValidator.safeOrFallback("/%ZZ")).isEqualTo("/");
        assertThat(ReturnToValidator.safeOrFallback("/%")).isEqualTo("/");
    }
}
