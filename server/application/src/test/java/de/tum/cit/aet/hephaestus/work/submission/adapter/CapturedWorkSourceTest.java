package de.tum.cit.aet.hephaestus.work.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ReviewDescriptors;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CapturedWorkSourceTest extends BaseUnitTest {
    private final CapturedVersionFacts facts = mock(CapturedVersionFacts.class);
    private final CapturedWorkSource source = new CapturedWorkSource(facts);

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldPermitStandingWorkOnlyForTheUsesOfTheContract(SourceUsePurpose purpose) {
        when(facts.ofWorks(1L, List.of(7L)))
                .thenReturn(List.of(
                        new CapturedVersionFacts.Fact(7L, ItemKind.CAPTURED_BOARD, 20L, UUID.randomUUID(), 1, true)));
        var board = new ItemRef(1L, 3L, new ItemKind(ItemKind.CAPTURED_BOARD), null);
        when(facts.boardId(board)).thenReturn(Optional.of(7L));

        assertThat(source.permits(board, purpose))
                .isEqualTo(ReviewDescriptors.all().isSourceUsePermitted(SourceKind.BOARD_ELEMENTS, purpose));
    }
}
