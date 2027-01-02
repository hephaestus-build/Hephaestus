package de.tum.cit.aet.hephaestus.platform.persistence.errors;

import org.hibernate.exception.ConstraintViolationException;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.springframework.dao.DataIntegrityViolationException;

public final class DataIntegrityViolationConstraints {

    private DataIntegrityViolationConstraints() {}

    public static boolean hasName(DataIntegrityViolationException exception, String expectedName) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return expectedName.equalsIgnoreCase(violation.getConstraintName());
            }
        }
        return false;
    }

    /** Whether a unique index of {@code table} refused the row. The database names the table of a refused row. */
    public static boolean isDuplicateIn(DataIntegrityViolationException exception, String table) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException refused) {
                var message = refused.getServerErrorMessage();
                return PSQLState.UNIQUE_VIOLATION.getState().equals(refused.getSQLState())
                        && message != null
                        && table.equals(message.getTable());
            }
        }
        return false;
    }
}
