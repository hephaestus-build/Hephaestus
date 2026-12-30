package de.tum.cit.aet.hephaestus.work.integrations.outline.documentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.Mockito;

class OutlineDocumentSelectorTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private OutlineDocumentRepository documentRepository;

    @Mock
    private Outline sources;

    @Mock
    private OutlineReaders readers;

    private OutlineDocumentSelector selector;

    @BeforeEach
    void setUp() {
        selector = new OutlineDocumentSelector(documentRepository, sources, readers);
    }

    @Test
    void blankOrNullQueryShortCircuitsWithoutTouchingTheRepository() {
        assertThat(selector.select(WORKSPACE_ID, 15L, null, 10)).isEmpty();
        assertThat(selector.select(WORKSPACE_ID, 15L, "   ", 10)).isEmpty();
        verifyNoInteractions(documentRepository);
    }

    @Test
    void nonPositiveLimitShortCircuitsWithoutTouchingTheRepository() {
        assertThat(selector.select(WORKSPACE_ID, 15L, "deploy OR rollback", 0)).isEmpty();
        verifyNoInteractions(documentRepository);
    }

    @Test
    void delegatesTrimmedQueryAndClampsTheLimit() {
        OutlineDocument hit = new OutlineDocument();
        var source = OutlineClientFixture.server(
                7L, WORKSPACE_ID, true, "https://wiki.example.com", "https://wiki.example.com", "team");
        when(sources.active(WORKSPACE_ID)).thenReturn(List.of(source));
        var reader = Mockito.mock(OutlineReaders.Reader.class);
        when(readers.viewer(WORKSPACE_ID, 15L, source)).thenReturn(Optional.of(reader));
        when(documentRepository.searchForReader(
                        WORKSPACE_ID, source, reader, "deploy OR rollback", OutlineDocumentSelector.MAX_LIMIT))
                .thenReturn(List.of(hit));

        List<OutlineDocument> result = selector.select(WORKSPACE_ID, 15L, "  deploy OR rollback  ", 500);

        assertThat(result).containsExactly(hit);
    }

    @Test
    void shouldShareThePageBetweenTheConnectionsThatTheReaderMayRead() {
        var first = connected(7L);
        var second = connected(8L);
        var closed = OutlineClientFixture.server(
                9L, WORKSPACE_ID, true, "https://wiki.example.com", "https://wiki.example.com", "team-9");
        when(sources.active(WORKSPACE_ID)).thenReturn(List.of(first.server(), closed, second.server()));
        when(readers.viewer(WORKSPACE_ID, 15L, closed)).thenReturn(Optional.empty());

        assertThat(selector.select(WORKSPACE_ID, 15L, "deploy", 3))
                .containsExactly(first.best(), second.best(), first.next());
    }

    private record Connected(Outline.Server server, OutlineDocument best, OutlineDocument next) {}

    private Connected connected(long id) {
        var server = OutlineClientFixture.server(
                id, WORKSPACE_ID, true, "https://wiki.example.com", "https://wiki.example.com", "team-" + id);
        var reader = Mockito.mock(OutlineReaders.Reader.class);
        var best = new OutlineDocument();
        var next = new OutlineDocument();
        when(readers.viewer(WORKSPACE_ID, 15L, server)).thenReturn(Optional.of(reader));
        when(documentRepository.searchForReader(WORKSPACE_ID, server, reader, "deploy", 3))
                .thenReturn(List.of(best, next));
        return new Connected(server, best, next);
    }

    @Test
    void shouldReadNoDocumentWithoutAConnectedOutline() {
        when(sources.active(WORKSPACE_ID)).thenReturn(List.of());

        assertThat(selector.select(WORKSPACE_ID, 15L, "deploy OR rollback", 10)).isEmpty();
        verifyNoInteractions(documentRepository);
    }
}
