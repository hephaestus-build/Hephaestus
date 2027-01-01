package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitCommitAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.RepositoryKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.simple.JdbcClient;

class GitCommitAuthorsTest extends BaseUnitTest {
    @Test
    void shouldBindTheWorkspaceThatStillSelectsTheMirror() throws SQLException {
        var pool = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(PreparedStatement.class);
        when(pool.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.getConnection()).thenReturn(connection);
        when(statement.executeQuery()).thenReturn(mock(ResultSet.class));
        var commit = mock(CommitDetails.class);
        when(commit.sha()).thenReturn("a".repeat(40));

        var authors = new GitCommitAuthors(JdbcClient.create(pool));
        assertThat(authors.authors(new RepositoryKey(17, 91), List.of(commit))).isEmpty();

        var sql = ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture());
        assertThat(sql.getValue())
                .contains(
                        "JOIN item_connection",
                        "root.workspace_id=?",
                        "root.removed_at IS NULL",
                        "place.id=gc.repository_id");
        verify(statement).setObject(1, 91L);
        verify(statement).setObject(3, 17L);
    }
}
