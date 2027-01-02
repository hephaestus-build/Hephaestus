package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class MissedCorrectionsTest {
    private final AnotherLook looks = mock(AnotherLook.class);

    static Stream<RuntimeException> gone() {
        return Stream.of(new SecurityException("The item is gone"), new EntityNotFoundException("Item", "7"));
    }

    /** An event whose listener fails comes again, and the work does not come back. */
    @ParameterizedTest
    @MethodSource("gone")
    void shouldEndWhenTheWorkIsGone(RuntimeException gone) {
        when(looks.request(any(), any())).thenThrow(gone);

        assertThatCode(() -> new MissedCorrections(looks)
                        .on(new MissedCorrections.Missed(1, 7, UUID.randomUUID(), "github")))
                .doesNotThrowAnyException();
    }
}
