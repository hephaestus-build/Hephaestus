package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import java.util.Arrays;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class AiModelScopeTest {
    /** The privacy journal records a choice that permits less, and a restore repeats only what the journal has. */
    @ParameterizedTest
    @MethodSource("changes")
    void shouldCountAChoiceAsPermittingLessExactlyWhenAScopeLosesAModel(@Nullable AiChoice before, AiChoice after) {
        boolean losesAModel = Arrays.stream(AiModelScope.values())
                .anyMatch(scope -> !scope.models(after).containsAll(scope.models(before)));

        assertThat(after.permitsLessThan(before)).isEqualTo(losesAModel);
    }

    private static Stream<Arguments> changes() {
        return Stream.concat(Stream.of((AiChoice) null), Arrays.stream(AiChoice.values()))
                .flatMap(before -> Arrays.stream(AiChoice.values()).map(after -> Arguments.of(before, after)));
    }
}
