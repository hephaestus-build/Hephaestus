package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Absent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Compared;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Comparison;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository.DocumentAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentController.OutlineComparisonDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineWorkReader.Target;
import de.tum.cit.aet.hephaestus.platform.web.errors.DeferredUntilException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class OutlineHistoryTest extends BaseUnitTest {
    private static final UUID FROM = UUID.randomUUID();
    private static final UUID TO = UUID.randomUUID();
    private static final Failed OUTAGE = new Failed("Outline answered with an error", true);

    private final OutlineWorkReader documents = mock(OutlineWorkReader.class);
    private final OutlineContent content = mock(OutlineContent.class);
    private final Outline.Access grant = mock(Outline.Access.class);
    private final Optional<Target> open = Optional.of(
            new Target(grant, new DocumentAccess("doc", "collection", 10, 2, "subject", 3, Instant.EPOCH), 1));

    private void current(String collection, long revision) {
        var document = new OutlineContent.Document(
                "doc",
                collection,
                null,
                null,
                null,
                null,
                null,
                null,
                Instant.EPOCH,
                null,
                null,
                null,
                null,
                null,
                BigDecimal.valueOf(revision),
                null);
        when(content.text(grant, OutlineContent.Part.READABLE_DOCUMENT, "doc", Mode.DELIVERY))
                .thenReturn(document);
    }

    @Test
    void refusesAMoveOrNewRevisionBeforeUsingThePreviousCollectionPermissions() {
        when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open);
        var history = new OutlineHistory(documents, content);
        current("private", 10);
        assertThat(history.compare(1, 2, 3, FROM, TO)).isEmpty();
        current("collection", 11);
        assertThat(history.compare(1, 2, 3, FROM, TO)).isEmpty();
        Mockito.verify(content, Mockito.never()).catalog(grant, Mode.DELIVERY);
        Mockito.verify(content, Mockito.never()).compare(grant, "doc", FROM, TO);
    }

    private void reader(boolean guest) {
        current("collection", 10);
        var entry = new OutlineContent.Entry("collection", "server", null, null, null, null, null, "read", null, null);
        when(content.catalog(grant, Mode.DELIVERY)).thenReturn(new OutlineContent.Entries(List.of(entry)));
        var member = new OutlineContent.PersonAccess("subject", "read");
        when(content.collectionAccess(grant, "collection", Mode.DELIVERY))
                .thenReturn(Optional.of(new OutlineContent.CollectionAccess(List.of(member), List.of())));
        when(content.listDocumentUsers(grant, "doc", "subject", Mode.DELIVERY))
                .thenReturn(List.of(new OutlineContent.DocumentUser("subject", guest)));
    }

    @Test
    void refusesHistoryBeforeFetchingEitherRevisionWhenTheReaderBecameAGuest() {
        when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open);
        reader(true);
        assertThat(new OutlineHistory(documents, content).compare(1, 2, 3, FROM, TO))
                .isEmpty();
        Mockito.verify(content, Mockito.never()).compare(grant, "doc", FROM, TO);
    }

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
        reader(false);
        when(content.compare(grant, "doc", FROM, TO)).thenThrow(limit);
        var history = new OutlineHistory(documents, content);

        when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open);
        assertThatThrownBy(() -> history.compare(1, 2, 3, FROM, TO)).isSameAs(limit);

        when(documents.comparison(1, 2, 3, FROM, TO)).thenReturn(open).thenReturn(Optional.empty());
        assertThat(history.compare(1, 2, 3, FROM, TO)).isEmpty();
    }

    private Optional<OutlineComparisonDTO> compared(Compared answer) {
        reader(false);
        when(content.compare(grant, "doc", FROM, TO)).thenReturn(answer);
        return new OutlineHistory(documents, content).compare(1, 2, 3, FROM, TO);
    }
}
