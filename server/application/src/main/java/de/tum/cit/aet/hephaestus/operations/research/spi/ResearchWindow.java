package de.tum.cit.aet.hephaestus.operations.research.spi;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a part reads: one workspace, the accounts whose research grant covers this export, and the half-open window
 * {@code [from, to)}.
 */
public record ResearchWindow(long workspaceId, List<Long> accounts, Instant from, Instant to) {

    /** The most rows of a kind that one export holds. */
    public enum Limit {
        RESULTS(200_000),
        FEEDBACK(100_000);

        private final int rows;

        Limit(int rows) {
            this.rows = rows;
        }

        public int rows() {
            return rows;
        }
    }

    public ResearchWindow {
        accounts = List.copyOf(accounts);
    }

    /** The accounts as the array that a native query binds. */
    public Long[] accountIds() {
        return accounts.toArray(Long[]::new);
    }

    /** The refusal of a window that holds more rows of a kind than an export may hold. */
    public static ResponseStatusException tooMany() {
        return new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_CONTENT, "The window holds too many records. Choose a shorter window.");
    }

    public void requireWithin(Limit limit, long count) {
        if (count > limit.rows()) {
            throw tooMany();
        }
    }
}
