package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Absent;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Compared;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comparison;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Failed;
import de.tum.cit.aet.hephaestus.platform.errors.DeferredUntilException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineDocumentController.OutlineComparisonDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineWorkReader.Target;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class OutlineHistoryTest extends BaseUnitTest {
    private static final UUID FROM = UUID.randomUUID();
    private static final UUID TO = UUID.randomUUID();
    private static final Failed OUTAGE = new Failed("Outline answered with an error", true);

    private final OutlineWorkReader documents = mock(OutlineWorkReader.class);
    private final OutlineContent content = mock(OutlineContent.class);
    private final Optional<Target> open = Optional.of(new Target(mock(Outline.Access.class), "subject", "doc", 1, 2));

    @Test
    void shouldTellAReaderOfBothRevisionsWhetherOutlineRefusedOrDidNotAnswer() {
        when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open);

        assertThat(compared(new Comparison("before", "after"))).contains(new OutlineComparisonDTO("before", "after"));
        assertThat(compared(Absent.INSTANCE)).isEmpty();
        assertThatThrownBy(() -> compared(OUTAGE))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void shouldTellNothingOfOutlineIfTheReaderLosesTheRevisionsDuringTheRead() {
        for (var answer : List.of(new Comparison("before", "after"), OUTAGE)) {
            when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open).thenReturn(Optional.empty());

            assertThat(compared(answer)).isEmpty();
        }
    }

    @Test
    void shouldTellOfALimitOnlyToAReaderWhoStillOpensTheRevisions() {
        var limit = new DeferredUntilException(Instant.parse("2026-01-01T00:00:00Z"));
        var target = open.orElseThrow();
        when(content.compare(target.grant(), target.subject(), target.document(), FROM, TO))
                .thenThrow(limit);
        var history = new OutlineHistory(documents, content);

        when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open);
        assertThatThrownBy(() -> history.compare(1, 2, 3, FROM, TO)).isSameAs(limit);

        when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open).thenReturn(Optional.empty());
        assertThat(history.compare(1, 2, 3, FROM, TO)).isEmpty();
    }

    private Optional<OutlineComparisonDTO> compared(Compared answer) {
        var target = open.orElseThrow();
        when(content.compare(target.grant(), target.subject(), target.document(), FROM, TO))
                .thenReturn(answer);
        return new OutlineHistory(documents, content).compare(1, 2, 3, FROM, TO);
    }
}
