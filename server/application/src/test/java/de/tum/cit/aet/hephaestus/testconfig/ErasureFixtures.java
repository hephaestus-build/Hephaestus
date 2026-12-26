package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import java.time.Duration;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Puts an admitted person erasure into a state that a test of its steps needs. */
public final class ErasureFixtures {
    private static final String OF_ACCOUNT = "scope_json::jsonb ->> 'accountId' = ?";

    private ErasureFixtures() {}

    /**
     * Marks the request as past its wait for open writes and its second selection. The next pass then starts the steps
     * with the selection that the request holds, also while a transaction of the test holds a row or the selection was
     * edited. A stopped request keeps its state.
     */
    public static void pastTheOpenWrites(JdbcTemplate jdbc, UUID request) {
        assertThat(jdbc.update(
                        "UPDATE person_data_request SET selected_again_at=clock_timestamp() WHERE id=? AND"
                                + " state IN ('ERASING','FAILED')",
                        request))
                .isOne();
    }

    /**
     * Runs the request as its scheduled runner does, without a wait for the open transactions of other tests. The pass
     * selects the person's data again, as after that wait. A request whose wait has begun ends it as in the product.
     */
    public static void run(PersonDataService erasures, UUID request) {
        endTheWait("open_writes_bound IS NULL AND id = ?", request);
        erasures.run(request);
        goOn(erasures, "id = ?", request);
    }

    /**
     * Erases the account as its deletion does, without a wait for the open transactions of other tests. Only an erasure
     * that this call admits looks for their end, for two seconds at most. A pass that stops the erasure after that wait
     * throws here too, as the pass of the deletion itself does.
     */
    public static void eraseAccount(PersonDataService erasures, long account) {
        endTheWait(OF_ACCOUNT, Long.toString(account));
        erasures.eraseForAccount(account);
        goOnPastOpenWrites(erasures, account);
        boolean stopped = Boolean.TRUE.equals(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM person_data_request WHERE state = 'FAILED' AND " + OF_ACCOUNT
                                + ")",
                        Boolean.class,
                        Long.toString(account)));
        if (stopped) throw new IllegalStateException("Account erasure has not completed");
    }

    /**
     * Goes on with an erasure that the product began by itself, without a wait for the open transactions of other tests.
     * The writers of the test have ended. It starts none: only a pass that ran records the wait.
     */
    public static void goOnPastOpenWrites(PersonDataService erasures, long account) {
        endTheWait(OF_ACCOUNT, Long.toString(account));
        goOn(erasures, OF_ACCOUNT, Long.toString(account));
    }

    /** The erasure waits for the end of a transaction that ended long ago: 3 is the first id of a cluster. */
    private static void endTheWait(String chosen, Object value) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE person_data_request SET open_writes_bound = '3'::xid8"
                                + " WHERE state = 'ERASING' AND selected_again_at IS NULL AND " + chosen,
                        value);
    }

    /**
     * An erasure first waits for every transaction that was open in the database when it began, so the transactions of
     * other tests hold it too. A later pass goes on with it, as in the product. A test of that wait calls the service.
     */
    private static void goOn(PersonDataService erasures, String chosen, Object value) {
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            var waiting = PostgreSQLTestContainer.ownerJdbc()
                    .queryForList(
                            "SELECT id FROM person_data_request WHERE state = 'ERASING' AND waiting_for = 'OPEN_WRITES'"
                                    + " AND " + chosen,
                            UUID.class,
                            value);
            waiting.forEach(erasures::run);
            return waiting.isEmpty();
        });
    }
}
