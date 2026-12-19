package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * An erasure that a server of the previous release admitted names the two mentor stores that this release dropped: the
 * answer votes and the check-in occurrences. This release fails such a request, and a retry keeps the stores'
 * selections, so it stays failed. The migration's first change set removes their keys: then the open erasure finishes,
 * and a retry of the failed one finishes too.
 */
class MentorDeadStoresErasureIntegrationTest extends BaseIntegrationTest {
    private static final Pattern KEY_REMOVAL =
            Pattern.compile("<changeSet id=\"1796893239000-0\".*?<!\\[CDATA\\[(.*?)]]>", Pattern.DOTALL);

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Test
    void shouldFinishAnOpenAndARetriedFailedErasureOnceTheMigrationRemovedTheDroppedStores() throws IOException {
        var administrator = new Account("Dropped-store erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID open = admitted(administratorId, "Person with an open erasure");
        UUID failed = admitted(administratorId, "Person with a failed erasure");
        namePreviousReleaseStores(open);
        namePreviousReleaseStores(failed);

        personData.run(failed);
        assertThat(state(failed)).isEqualTo(PersonDataRequest.State.FAILED);
        personData.requestErasure(failed, administratorId, true, false);
        personData.run(failed);
        assertThat(state(failed))
                .as("a retry keeps the dropped stores, so it fails again")
                .isEqualTo(PersonDataRequest.State.FAILED);

        PostgreSQLTestContainer.ownerJdbc().execute(keyRemoval());

        personData.run(open);
        assertThat(state(open)).as("the open erasure finishes").isEqualTo(PersonDataRequest.State.COMPLETE);
        personData.requestErasure(failed, administratorId, true, false);
        personData.run(failed);
        assertThat(state(failed))
                .as("a retry of the failed erasure finishes")
                .isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private UUID admitted(long administratorId, String name) {
        long person =
                Objects.requireNonNull(accounts.saveAndFlush(new Account(name)).getId());
        UUID id =
                personData.preview(administratorId, person, List.of()).request().getId();
        personData.requestErasure(id, administratorId, true, false);
        return id;
    }

    /** As a server of the previous release froze it: each dropped store has a selection and a count. */
    private static void namePreviousReleaseStores(UUID id) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                        UPDATE person_data_request SET
                            selections_json = (CAST(selections_json AS jsonb) || (
                                SELECT jsonb_object_agg(store, selection) FROM unnest(ARRAY['mentor_answer_vote',
                                    'mentor_check_in_occurrence']) store,
                                    LATERAL (SELECT value AS selection FROM jsonb_each(CAST(selections_json AS jsonb))
                                        LIMIT 1) any_selection))::text,
                            counts_json = (CAST(counts_json AS jsonb)
                                || '{"mentor_answer_vote":0,"mentor_check_in_occurrence":0}'::jsonb)::text
                        WHERE id = ?
                        """, id);
    }

    private PersonDataRequest.State state(UUID id) {
        return personData.get(id).request().getState();
    }

    private static String keyRemoval() throws IOException {
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-chore-mentor-dead-stores.xml");
        assertThat(files).as("the migration's changelog").hasSize(1);
        var changelog = new String(files[0].getContentAsByteArray(), StandardCharsets.UTF_8);
        var matcher = KEY_REMOVAL.matcher(changelog);
        assertThat(matcher.find()).as("the migration's key removal").isTrue();
        return matcher.group(1);
    }
}
