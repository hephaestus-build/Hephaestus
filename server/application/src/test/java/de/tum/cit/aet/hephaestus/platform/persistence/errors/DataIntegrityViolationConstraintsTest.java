package de.tum.cit.aet.hephaestus.platform.persistence.errors;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.sql.SQLException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataIntegrityViolationException;

class DataIntegrityViolationConstraintsTest extends BaseUnitTest {

    @Test
    void matchesNamedConstraintInCauseChain() {
        var cause = new ConstraintViolationException("duplicate", new SQLException(), "UK_PRACTICE_WORKSPACE_SLUG");
        var exception = new DataIntegrityViolationException("save failed", new RuntimeException(cause));

        assertThat(DataIntegrityViolationConstraints.hasName(exception, "uk_practice_workspace_slug"))
                .isTrue();
    }

    @Test
    void rejectsDifferentOrUnnamedIntegrityViolations() {
        var cause = new ConstraintViolationException("duplicate", new SQLException(), "some_other_constraint");

        assertThat(DataIntegrityViolationConstraints.hasName(
                        new DataIntegrityViolationException("save failed", cause), "uk_practice_workspace_slug"))
                .isFalse();
        assertThat(DataIntegrityViolationConstraints.hasName(
                        new DataIntegrityViolationException("save failed"), "uk_practice_workspace_slug"))
                .isFalse();
    }

    @Test
    void shouldFindADuplicateOnlyInItsOwnTable() {
        assertThat(DataIntegrityViolationConstraints.isDuplicateIn(refused("23505", "connection"), "connection"))
                .isTrue();
        assertThat(DataIntegrityViolationConstraints.isDuplicateIn(refused("23505", "connection_audit"), "connection"))
                .isFalse();
        assertThat(DataIntegrityViolationConstraints.isDuplicateIn(refused("23514", "connection"), "connection"))
                .isFalse();
        assertThat(DataIntegrityViolationConstraints.isDuplicateIn(
                        new DataIntegrityViolationException("save failed"), "connection"))
                .isFalse();
    }

    private static DataIntegrityViolationException refused(String state, String table) {
        var answer = new PSQLException(
                new ServerErrorMessage("SERROR\0C" + state + "\0Mrefused\0t" + table + "\0nuq_any\0\0"));
        return new DataIntegrityViolationException(
                "save failed", new ConstraintViolationException("refused", answer, "uq_any"));
    }
}
