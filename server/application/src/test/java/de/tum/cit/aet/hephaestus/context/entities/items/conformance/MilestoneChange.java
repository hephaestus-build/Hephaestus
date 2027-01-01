package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import de.tum.cit.aet.hephaestus.context.entities.items.conformance.InboundDeliveryContract.Change;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.InboundDeliveryContract.Delivery;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The title of the only milestone of a repository or project, which both code hosts send with the time of its last
 * update.
 *
 * @param rows the milestones in the tables of the tool, up to the id of the repository or project
 */
record MilestoneChange(JdbcTemplate jdbc, String rows, long id, Sender sender) implements Change {
    static final String GITHUB = " FROM github.milestone WHERE repository_id = ?";
    static final String GITLAB = " FROM gitlab.milestone WHERE project_id = ?";

    /** Signs the delivery {@code id} of a milestone with this title and update time. */
    interface Sender {
        Delivery send(String title, String updatedAt, String id);
    }

    @Override
    public Delivery delivery(int version, String id) {
        return sender.send(expected(version), "2026-01-0" + version + "T00:00:00Z", id);
    }

    @Override
    public String expected(int version) {
        return "Milestone " + version;
    }

    @Override
    public @Nullable String stored() {
        return jdbc.queryForList("SELECT title" + rows, String.class, id).stream()
                .map(Objects::requireNonNull)
                .findFirst()
                .orElse(null);
    }

    @Override
    public void undo() {
        jdbc.update("DELETE" + rows, id);
    }
}
