package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Requests never leave the table, so the reads that look only for active erasures must not scan every receipt. */
class ActiveErasureRequestReadPlanIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private IdentityRestrictionService restrictions;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private EvidenceFolderPersonDataCatalog evidence;

    @Autowired
    private IdentityProviderRepository providers;

    @ParameterizedTest
    @EnumSource(PersonDataRequest.State.class)
    void shouldSuppressAReviewJobOnlyWhileItsErasureIsActive(PersonDataRequest.State state) {
        UUID job = UUID.randomUUID();
        request(state, job);

        assertThat(restrictions.isReviewJobSuppressed(job))
                .isEqualTo(state == PersonDataRequest.State.ERASING || state == PersonDataRequest.State.FAILED);
        assertThat(restrictions.isReviewJobSuppressed(UUID.randomUUID())).isFalse();
    }

    /** #5621: a job that only its evidence copy names is stopped, through the selection that the store freezes. */
    @ParameterizedTest
    @EnumSource(PersonDataRequest.State.class)
    void shouldSuppressAJobThatOnlyItsEvidenceCopyNamesWhileItsErasureIsActive(PersonDataRequest.State state) {
        UUID copied = UUID.randomUUID();
        request(state, mapper.writeValueAsString(Map.of("person_evidence_copy", copySelection(copied))));
        boolean active = state == PersonDataRequest.State.ERASING || state == PersonDataRequest.State.FAILED;

        assertThat(restrictions.isReviewJobSuppressed(copied)).isEqualTo(active);
        assertThat(restrictions.isReviewJobSuppressed(UUID.randomUUID())).isFalse();
    }

    /** A read of many jobs answers for each job what its single check answers, through either kind of selection. */
    @ParameterizedTest
    @EnumSource(PersonDataRequest.State.class)
    void shouldSuppressInOneReadExactlyTheJobsThatTheirSingleChecksSuppress(PersonDataRequest.State state) {
        UUID job = UUID.randomUUID();
        UUID copied = UUID.randomUUID();
        request(
                state,
                mapper.writeValueAsString(Map.of(
                        "review_job",
                        new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of("id", job.toString())))),
                        "person_evidence_copy",
                        copySelection(copied))));
        var jobs = List.of(job, copied, UUID.randomUUID());
        boolean active = state == PersonDataRequest.State.ERASING || state == PersonDataRequest.State.FAILED;

        assertThat(restrictions.suppressedReviewJobs(jobs))
                .isEqualTo(jobs.stream()
                        .filter(restrictions::isReviewJobSuppressed)
                        .collect(Collectors.toSet()))
                .isEqualTo(active ? Set.of(job, copied) : Set.of());
        assertThat(restrictions.suppressedReviewJobs(List.of())).isEmpty();
    }

    /** #5223: a result that an active erasure froze for deletion is suppressed until the erasure completes. */
    @ParameterizedTest
    @EnumSource(PersonDataRequest.State.class)
    void shouldSuppressAFrozenResultOnlyWhileItsErasureIsActive(PersonDataRequest.State state) {
        UUID result = UUID.randomUUID();
        request(state, "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + result + "\",\"workspace_id\":\"1\"}}]}}");
        boolean active = state == PersonDataRequest.State.ERASING || state == PersonDataRequest.State.FAILED;

        assertThat(restrictions.suppressedResults(List.of(result, UUID.randomUUID())))
                .isEqualTo(active ? Set.of(result) : Set.of());
        assertThat(restrictions.suppressedResults(List.of())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(PersonDataRequest.State.class)
    void shouldSuppressAFrozenTrialOnlyWhileItsErasureIsActive(PersonDataRequest.State state) {
        UUID trial = UUID.randomUUID();
        request(state, "{\"trial\":{\"rows\":[{\"columns\":{\"id\":\"" + trial + "\",\"workspace_id\":\"1\"}}]}}");
        boolean active = state == PersonDataRequest.State.ERASING || state == PersonDataRequest.State.FAILED;

        assertThat(restrictions.isTrialSuppressed(trial)).isEqualTo(active);
        assertThat(restrictions.isTrialSuppressed(UUID.randomUUID())).isFalse();
    }

    @Test
    void shouldReadActiveErasuresThroughAnIndexWhenTheTableHoldsReceipts() {
        request(PersonDataRequest.State.COMPLETE, UUID.randomUUID());

        var suppressed = reads.measure(() -> restrictions.isReviewJobSuppressed(UUID.randomUUID()));
        var suppressedJobs =
                reads.measure(() -> restrictions.suppressedReviewJobs(List.of(UUID.randomUUID(), UUID.randomUUID())));
        var interrupted = reads.measure(() -> requests.findInterruptedForPerson(1L, "[]"));
        var suppressedResults =
                reads.measure(() -> restrictions.suppressedResults(List.of(UUID.randomUUID(), UUID.randomUUID())));

        assertThat(plans.fullScans(suppressed.sql())).isEmpty();
        assertThat(plans.fullScans(suppressedJobs.sql())).isEmpty();
        assertThat(plans.fullScans(interrupted.sql())).isEmpty();
        assertThat(plans.fullScans(suppressedResults.sql())).isEmpty();
    }

    /** The evidence-copy selection that the store itself freezes for a person whom a copy of the job names. */
    private PersonDataSelection copySelection(UUID job) {
        String origin = "https://fence-" + UUID.randomUUID() + ".example";
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES (?,?,?,'READY',CAST(? AS jsonb))",
                UUID.randomUUID(),
                1L,
                job,
                mapper.writeValueAsString(Map.of(
                        "identities",
                        List.of(Map.of("providerType", "GITLAB", "providerOrigin", origin, "subject", "42")))));
        var person = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
        PersonDataContributor store = evidence.contributors().stream()
                .filter(contributor -> contributor.store().equals("person_evidence_copy"))
                .findFirst()
                .orElseThrow();
        var selection = store.select(person);
        assertThat(selection.rows()).hasSize(1);
        return selection;
    }

    /** Reaches each state the way the service does; only the preview expiry is SQL. */
    private void request(PersonDataRequest.State state, UUID job) {
        request(state, "{\"review_job\":{\"rows\":[{\"columns\":{\"id\":\"" + job + "\"}}]}}");
    }

    private void request(PersonDataRequest.State state, String selections) {
        var request = new PersonDataRequest();
        // An account export of any test reads the scope of every active request.
        request.setScopeJson(mapper.writeValueAsString(new PersonScope(null, List.of(), List.of())));
        request.setSelectionsJson(selections);
        switch (state) {
            case PREVIEW, EXPIRED -> {}
            case ERASING -> request.startErasure(null);
            case FAILED -> {
                request.startErasure(null);
                request.fail("TEST");
            }
            case COMPLETE -> {
                request.startErasure(null);
                request.complete(Instant.now());
            }
        }
        requests.saveAndFlush(request);
        if (state == PersonDataRequest.State.EXPIRED)
            jdbc.update(
                    "UPDATE person_data_request SET state='EXPIRED',scope_json=NULL,selections_json=NULL WHERE id=?",
                    request.getId());
    }
}
