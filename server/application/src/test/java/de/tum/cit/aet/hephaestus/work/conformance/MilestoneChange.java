package de.tum.cit.aet.hephaestus.work.conformance;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.work.conformance.InboundDeliveryContract.Change;
import de.tum.cit.aet.hephaestus.work.conformance.InboundDeliveryContract.Delivery;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** The title of one milestone, which both code hosts send with the time of its last update. */
record MilestoneChange(JdbcTemplate jdbc, Place place, Sender sender) implements Change {
    /** Signs the delivery {@code id} of a milestone with this title and update time. */
    interface Sender {
        Delivery send(String title, String updatedAt, String id);
    }

    /** Stores the repository or project that the workspace takes under {@code nativeId}. */
    static MilestoneChange inPlace(
            JdbcTemplate jdbc, IdentityProvider provider, long nativeId, String path, Sender sender) {
        return new MilestoneChange(jdbc, StoredWorkFixtures.place(jdbc, provider, path, nativeId, "PRIVATE"), sender);
    }

    private String ofPlace() {
        return place.gitHub()
                ? " FROM github.milestone WHERE repository_id = ?"
                : " FROM gitlab.milestone WHERE project_id = ?";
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
        return jdbc.queryForList("SELECT title" + ofPlace(), String.class, place.id()).stream()
                .map(Objects::requireNonNull)
                .findFirst()
                .orElse(null);
    }

    @Override
    public void undo() {
        jdbc.update("DELETE" + ofPlace(), place.id());
    }
}
