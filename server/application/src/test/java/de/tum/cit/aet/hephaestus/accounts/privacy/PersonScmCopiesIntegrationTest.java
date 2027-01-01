package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class PersonScmCopiesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ExportRunner exportRunner;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PersonDataService service;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldEraseExactAuthoredCopiesAndKeepAnotherAuthorsWorkWhenOnlyItsCommitterIsErased() {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://scm-copies.example.test"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var other = users.saveAndFlush(TestUserFactory.createUser(84L, "other", provider));
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        administrator = accounts.saveAndFlush(administrator);
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                "github.repository",
                Map.of("id", 995601L, "native_id", 995601L, "server_id", Objects.requireNonNull(provider.getId())));
        for (int n = 0; n < 2; n++) {
            long commit = 995604L + n;
            rows.insert(
                    "github.milestone",
                    Map.of(
                            "id",
                            995602L + n,
                            "native_id",
                            995602L + n,
                            "server_id",
                            Objects.requireNonNull(provider.getId()),
                            "repository_id",
                            995601L,
                            "creator_id",
                            n == 0 ? target.getId() : other.getId(),
                            "number",
                            n + 1,
                            "state",
                            "OPEN",
                            "title",
                            n == 0 ? "Target milestone" : "Other milestone",
                            "description",
                            n == 0 ? "Target milestone content" : "Other milestone content"));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            commit,
                            "repository_id",
                            995601L,
                            "sha",
                            (n == 0 ? "a" : "b").repeat(40),
                            "author_id",
                            n == 0 ? target.getId() : other.getId(),
                            "committer_id",
                            n == 0 ? other.getId() : target.getId(),
                            "message",
                            n == 0 ? "Target commit" : "Other commit"));
            rows.insert(
                    "commit_file_change",
                    Map.of(
                            "id",
                            995606L + n,
                            "commit_id",
                            commit,
                            "filename",
                            n == 0 ? "target-path" : "other-path",
                            "change_type",
                            "MODIFIED"));
        }
        rows.insert(
                "git_commit",
                Map.of(
                        "id",
                        995608L,
                        "repository_id",
                        995601L,
                        "sha",
                        "c".repeat(40),
                        "author_id",
                        other.getId(),
                        "message",
                        "Co-authored work",
                        "message_body",
                        "Target co-author copy"));
        rows.insert(
                "commit_contributor",
                Map.of(
                        "id",
                        995609L,
                        "commit_id",
                        995608L,
                        "user_id",
                        target.getId(),
                        "role",
                        "CO_AUTHOR",
                        "name",
                        "Target co-author",
                        "email",
                        "target@example.test",
                        "ordinal",
                        1));
        rows.insert(
                "commit_contributor",
                Map.of(
                        "id",
                        995610L,
                        "commit_id",
                        995608L,
                        "user_id",
                        other.getId(),
                        "role",
                        "AUTHOR",
                        "name",
                        "Other author",
                        "email",
                        "other@example.test",
                        "ordinal",
                        0));
        rows.insert(
                "commit_file_change",
                Map.of("id", 995611L, "commit_id", 995608L, "filename", "co-authored-path", "change_type", "MODIFIED"));
        jdbc.update("UPDATE git_commit SET author_email = 'target@example.test' WHERE id = 995604");
        // Both emails wait for a connection that can ask about them.
        jdbc.update("""
                INSERT INTO commit_identity_resolution(repository_id, commit_id, contributor_id, source, state, attempts)
                VALUES (995601, 995604, NULL, 'AUTHOR', 'PENDING', 0),
                       (995601, 995608, 995609, 'CONTRIBUTOR', 'PENDING', 0)
                """);
        long adminId = Objects.requireNonNull(administrator.getId());
        var preview = service.preview(
                adminId, null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)));
        var export = personDataSteps
                .previewFile(
                        exportRunner,
                        service,
                        Objects.requireNonNull(transactions.getTransactionManager()),
                        preview.request().getId())
                .path("stores");
        assertThat(export.path("git_repository_history").size()).isEqualTo(1);
        assertThat(export.path("git_repository_history").get(0).path("id").asLong())
                .isEqualTo(995601L);
        assertThat(export.path("git_repository_history")
                        .get(0)
                        .path("server_id")
                        .asLong())
                .isEqualTo(provider.getId());
        assertThat(export.path("git_repository_history").toString()).doesNotContain("author_email", "committer_email");
        assertThat(export.path("github.milestone").size()).isEqualTo(1);
        assertThat(export.path("github.milestone").get(0).path("description").asString())
                .isEqualTo("Target milestone content");
        assertThat(export.path("commit_file_change").size()).isEqualTo(2);
        assertThat(export.path("git_commit_authored_content").size()).isEqualTo(2);
        // The message of a commit that the person only co-authored is its author's text.
        assertThat(export.path("git_commit_authored_content").toString())
                .contains("Target commit")
                .doesNotContain(
                        "Co-authored work", "Target co-author copy", "other@example.test", "Other author", "author_id");
        assertThat(export.path("commit_file_change").get(0).path("filename").asString())
                .isEqualTo("target-path");
        assertThat(export.toString()).doesNotContain("Other milestone content", "other-path", "Other commit");
        service.requestErasure(preview.request().getId(), adminId, true, false);
        service.run(preview.request().getId());
        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT creator_id IS NULL AND description IS NULL AND title='Erased work' FROM github.milestone WHERE id=995602",
                        Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT description FROM github.milestone WHERE id=995603", String.class))
                .isEqualTo("Other milestone content");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM github.repository WHERE id=995601", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commit_file_change WHERE id=995606", Long.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT filename FROM commit_file_change WHERE id=995607", String.class))
                .isEqualTo("other-path");
        assertThat(jdbc.queryForObject(
                        "SELECT committer_id IS NULL AND message='Other commit' FROM git_commit WHERE id=995605",
                        Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT author_id=? AND message='' AND message_body IS NULL FROM git_commit WHERE id=995608",
                        Boolean.class,
                        other.getId()))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commit_contributor WHERE id=995609", Long.class))
                .isZero();
        assertThat(jdbc.queryForList(
                        "SELECT c.author_email FROM commit_identity_resolution q JOIN git_commit c ON c.id=q.commit_id",
                        String.class))
                .as("a waiting row of the queue names the commit, and no email is left on it")
                .containsExactly((String) null);
        assertThat(jdbc.queryForObject("SELECT name FROM commit_contributor WHERE id=995610", String.class))
                .isEqualTo("Other author");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commit_file_change WHERE id=995611", Long.class))
                .isZero();
    }

    @Test
    void shouldKeepTheDiffContextOfTheirReviewComment() {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://diff-context.example.test"));
        long serverId = Objects.requireNonNull(provider.getId());
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "reviewing-target", provider));
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String diffHunk = "@@ -1 +1 @@\n-old line\n+new line";
        // The seeder resolves no foreign keys, so the review comment is seeded without its review and thread.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            new SchemaRowSeeder(jdbc)
                    .insert(
                            "github.review_comment",
                            Map.of(
                                    "id",
                                    996605L,
                                    "native_id",
                                    996605L,
                                    "server_id",
                                    serverId,
                                    "author_id",
                                    target.getId(),
                                    "body",
                                    "Target review words",
                                    "diff_hunk",
                                    diffHunk));
        });

        var preview = service.preview(adminId, null, List.of(new PersonIdentity(serverId, "42", null)));
        service.requestErasure(preview.request().getId(), adminId, true, false);
        service.run(preview.request().getId());

        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT author_id IS NULL AND body IS NULL AND diff_hunk=? FROM github.review_comment"
                                + " WHERE id=996605",
                        Boolean.class,
                        diffHunk))
                .as("the review comment keeps the repository code that it points at")
                .isTrue();
    }
}
