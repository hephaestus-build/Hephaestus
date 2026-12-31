package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class SuppressedPeopleIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private SuppressedPeople people;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldRefuseOnlyACopyThatNamesAnErasedPerson() {
        long gitHub = Objects.requireNonNull(ensureGitHubProvider().getId());
        jdbc.execute("""
                INSERT INTO identity_provider(id,type,server_url,outline_origin) VALUES
                    (973301,'GITHUB','https://github-973301.test',NULL),
                    (973302,'OUTLINE','https://outline-973302.test','https://outline-973302.test');
                INSERT INTO account(id,display_name) VALUES (973303,'Linked Person');
                """);
        jdbc.update("""
                INSERT INTO identity(id,account_id,provider_id,provider_user_key,linked_via)
                VALUES (973304,973303,?,'only-linked','SIGN_IN')
                """, gitHub);
        restrict(gitHub, "erased", "ERASED");
        restrict(gitHub, "hidden", "HIDE_PUBLIC");
        restrict(973302, "outline-erased", "ERASED");
        var erased = new PersonCopyIdentity("GITHUB", "https://github.com", "erased", null);
        var hidden = new PersonCopyIdentity("GITHUB", "https://github.com", "hidden", null);
        var linked = new PersonCopyIdentity("GITHUB", "https://github.com", "only-linked", null);
        var elsewhere = new PersonCopyIdentity("GITHUB", "https://github-973301.test", "erased", null);
        var firstTeam = new PersonCopyIdentity("OUTLINE", "https://outline-973302.test", "outline-erased", "team-1");
        var secondTeam = new PersonCopyIdentity("OUTLINE", "https://outline-973302.test", "outline-erased", "team-2");

        assertThat(List.of(erased, hidden, linked, elsewhere, firstTeam, secondTeam))
                .filteredOn(person -> people.isSuppressed(List.of(person)))
                .as("another restriction, a link, or the same key at another server refuses nothing;"
                        + " an Outline erasure without a team refuses each team")
                .containsExactly(erased, firstTeam, secondTeam);
        assertThat(people.isSuppressed(List.of(hidden, erased)))
                .as("one erased person refuses the whole copy")
                .isTrue();
    }

    private void restrict(long providerId, String key, String kind) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind) VALUES (?,?,?,'',?)",
                UUID.randomUUID(),
                providerId,
                key,
                kind);
    }
}
