package de.tum.cit.aet.hephaestus.work.conformance;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.work.conformance.InboundDeliveryContract.Change;
import de.tum.cit.aet.hephaestus.work.conformance.InboundDeliveryContract.Delivery;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** The title of one milestone, which both code hosts send with the time of its last update. */
record MilestoneChange(JdbcTemplate jdbc, long repositoryId, Sender sender) implements Change {
    /** Signs the delivery {@code id} of a milestone with this title and update time. */
    interface Sender {
        Delivery send(String title, String updatedAt, String id);
    }

    /** Stores the repository that {@code workspace} monitors under {@code nativeId}. */
    static MilestoneChange inRepository(
            JdbcTemplate jdbc,
            RepositoryRepository repositories,
            IdentityProvider provider,
            long nativeId,
            String path,
            Sender sender) {
        var repository = new Repository();
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(nativeId);
        repository.setName(path.substring(path.lastIndexOf('/') + 1));
        repository.setNameWithOwner(path);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + path);
        repository.setPushedAt(Instant.parse("2026-01-01T00:00:00Z"));
        repository.setVisibility(Repository.Visibility.PRIVATE);
        long id = Objects.requireNonNull(
                repositories.saveAndFlush(repository).getId());
        return new MilestoneChange(jdbc, id, sender);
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
        return jdbc
                .queryForList("SELECT title FROM milestone WHERE repository_id = ?", String.class, repositoryId)
                .stream()
                .map(Objects::requireNonNull)
                .findFirst()
                .orElse(null);
    }

    @Override
    public void undo() {
        jdbc.update("DELETE FROM milestone WHERE repository_id = ?", repositoryId);
    }
}
