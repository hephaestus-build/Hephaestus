package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AppliesWhenClauseTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "/etc/passwd",
                "../secret",
                "src/./file.ts",
                ".git/config",
                "src\\file.ts",
                "src/**/*.{ts,tsx}",
                "C:/secret",
                "src//file.ts"
            })
    void shouldRejectPathsOutsideTheRelativeAntGrammar(String path) {
        assertThatThrownBy(() -> new AppliesWhenClause(List.of(path), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldUseLiteralDiffText() {
        assertThat(new AppliesWhenClause(null, List.of(".*(password|token).*"), null, null).diffContains())
                .containsExactly(".*(password|token).*");
    }
}
