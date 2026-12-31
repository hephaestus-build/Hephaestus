package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RunEvaluationWorkTest {
    @Test
    void shouldWakeTheEvaluationWhenARunChanges() {
        var observer = mock(EvaluationObservations.class);
        new RunEvaluationWork(mock(OwnerScope.class), mock(ReviewRunRepository.class), observer)
                .changed(new RunUpdates.Change(7, UUID.randomUUID()));
        verify(observer).changed();
    }
}
