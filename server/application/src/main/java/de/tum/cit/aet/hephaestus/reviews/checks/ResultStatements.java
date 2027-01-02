package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks.By;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Binds each batch of answers and Findings to the same pinned run. */
@Repository
@RequiredArgsConstructor
public class ResultStatements {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    public void write(By by, String insert, List<?> rows) {
        if (!rows.isEmpty()) bind(by, insert, rows).update();
    }

    public JdbcClient.StatementSpec bind(By by, String sql, List<?> rows) {
        // A statement ignores a parameter that it does not name.
        return jdbc.sql(sql)
                .param("workspace", by.workspace())
                .param("review", by.review())
                .param("run", by.run())
                .param("item", by.item())
                .param("itemVersion", by.version())
                .param("workflow", by.workflow())
                .param("workflowVersion", by.workflowVersion())
                .param("rows", json.writeValueAsString(rows));
    }
}
