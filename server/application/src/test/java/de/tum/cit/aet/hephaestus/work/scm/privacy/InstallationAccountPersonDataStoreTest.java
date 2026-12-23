package de.tum.cit.aet.hephaestus.work.scm.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

class InstallationAccountPersonDataStoreTest extends BaseUnitTest {

    private static final String GITHUB = "https://github.com";

    @Test
    @SuppressWarnings("unchecked") // The matcher for a row mapper has no type argument.
    void shouldSelectTheConnectionsInTheTextOrderOfTheirIdsWhateverOrderTheReadsHave() throws Exception {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var sources = mock(SourceConnections.class);
        var first = ownWorkspace(3);
        var second = ownWorkspace(20);
        doAnswer(call -> {
                    RowMapper<Object> mapper = call.getArgument(2);
                    return List.of(mapper.mapRow(first, 0), mapper.mapRow(second, 1));
                })
                .when(jdbc)
                .query(anyString(), anyMap(), any(RowMapper.class));
        when(sources.findAll(3))
                .thenReturn(List.of(
                        SourceConnectionFixtures.gitHubToken(9, GITHUB),
                        SourceConnectionFixtures.gitHubToken(11, GITHUB)));
        when(sources.findAll(20)).thenReturn(List.of(SourceConnectionFixtures.gitHubToken(10, GITHUB)));
        var store = new InstallationAccountPersonDataStore(
                jdbc,
                JsonMapper.builder().build(),
                sources,
                mock(ConnectionQueries.class),
                mock(ErasedNamespaces.class));

        var selection = store.select(new PersonScope(1L, List.of(), List.of(5L)));

        assertThat(selection.rows()).containsExactly(row("10", "20"), row("11", "3"), row("9", "3"));
    }

    private static ResultSet ownWorkspace(long id) throws Exception {
        var row = mock(ResultSet.class);
        when(row.getLong(1)).thenReturn(id);
        when(row.getString(2)).thenReturn("GITHUB");
        when(row.getString(3)).thenReturn(GITHUB);
        return row;
    }

    private static RowKey row(String id, String workspaceId) {
        return new RowKey(Map.of("id", id, "workspace_id", workspaceId));
    }
}
