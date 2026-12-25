package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Puts an admitted person erasure into a state that a test of its steps needs. */
public final class ErasureFixtures {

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
}
