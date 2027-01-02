package de.tum.cit.aet.hephaestus.reviews.requests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class GeneratedPathsTest {
    @Test
    void shouldMatchCaseSensitivelyAndAtRepositoryRoot() {
        assertThat(GeneratedPaths.matches(List.of("*.ts"), "src/a.ts")).isFalse();
        assertThat(GeneratedPaths.matches(List.of("*.ts"), "a.ts")).isTrue();
        assertThat(GeneratedPaths.matches(List.of("generated/**"), "Generated/a.ts"))
                .isFalse();
        assertThat(GeneratedPaths.matches(List.of("a/?.ts"), "a/b.ts")).isTrue();
        assertThat(GeneratedPaths.matches(List.of("a/?.ts"), "a/bb.ts")).isFalse();
        assertThat(GeneratedPaths.matches(List.of("a/**/*.ts"), "a/b.ts")).isTrue();
    }

    @Test
    void shouldNormalizeThePatternsOfARepository() {
        assertThat(GeneratedPaths.normalize(List.of())).isEmpty();
        assertThat(GeneratedPaths.normalize(List.of(" b/** ", "a/**", "b/**"))).containsExactly("a/**", "b/**");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", " ", "/generated/**", "!generated/**", "../generated/**", "a/../b", "a\\b", "{path:.*}"})
    void shouldRejectUnsafeOrUnsupportedPatternSyntax(String pattern) {
        assertThatThrownBy(() -> GeneratedPaths.normalize(List.of(pattern)))
                .isInstanceOf(InvalidReviewScopeException.class);
    }

    @Test
    void shouldBoundPatternsWhenAdminSavesSettings() {
        assertThatThrownBy(() -> GeneratedPaths.normalize(Collections.nCopies(101, "a/**")))
                .isInstanceOf(InvalidReviewScopeException.class);
        assertThatThrownBy(() -> GeneratedPaths.normalize(List.of("a".repeat(513))))
                .isInstanceOf(InvalidReviewScopeException.class);
    }
}
