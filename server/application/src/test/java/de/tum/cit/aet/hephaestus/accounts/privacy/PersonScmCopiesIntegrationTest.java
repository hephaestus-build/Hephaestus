package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class PersonScmCopiesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext beans;

    /** The stores of a person's commits, milestones and review comments. */
    private PersonDataService service;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void eraseOnlyTheCopies() {
        service = TestErasure.of(beans)
                .only(
                        "user",
                        "git_repository_history",
                        "milestone",
                        "git_commit",
                        "git_commit_committer",
                        "git_commit_authored_content",
                        "commit_contributor",
                        "commit_file_change",
                        "pull_request_review_comment")
                .build();
    }

    @Test
    void shouldEraseExactAuthoredCopiesAndKeepAnotherAuthorsWorkWhenOnlyItsCommitterIsErased() {
        databaseTestUtils.cleanDatabase();
        var provider = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITLAB, "https://scm-copies.example.test");
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var other = users.saveAndFlush(TestUserFactory.createUser(84L, "other", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                "repository",
                Map.of("id", 995601L, "native_id", 995601L, "provider_id", Objects.requireNonNull(provider.getId())));
        for (int n = 0; n < 2; n++) {
            long commit = 995604L + n;
            rows.insert(
                    "milestone",
                    Map.of(
                            "id",
                            995602L + n,
                            "native_id",
                            995602L + n,
                            "provider_id",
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
        var export = PersonDataBundles.of(
                        service,
                        Objects.requireNonNull(transactions.getTransactionManager()),
                        preview.request().getId())
                .path("stores");
        assertThat(export.path("git_repository_history").size()).isEqualTo(1);
        assertThat(export.path("git_repository_history").get(0).path("id").asLong())
                .isEqualTo(995601L);
        assertThat(export.path("git_repository_history")
                        .get(0)
                        .path("provider_id")
                        .asLong())
                .isEqualTo(provider.getId());
        assertThat(export.path("git_repository_history").toString()).doesNotContain("author_email", "committer_email");
        assertThat(export.path("milestone").size()).isEqualTo(1);
        assertThat(export.path("milestone").get(0).path("description").asString())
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
        ErasureFixtures.run(service, preview.request().getId());
        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT creator_id IS NULL AND description IS NULL AND title='Erased work' FROM milestone WHERE id=995602",
                        Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT description FROM milestone WHERE id=995603", String.class))
                .isEqualTo("Other milestone content");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM repository WHERE id=995601", Long.class))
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
                        "SELECT c.author_email FROM commit_identity_resolution q JOIN git_commit c ON c.id=q.commit_id"
                                + " WHERE q.repository_id=995601",
                        String.class))
                .as("a waiting row of the queue names the commit, and no email is left on it")
                .containsExactly((String) null);
        assertThat(jdbc.queryForObject("SELECT name FROM commit_contributor WHERE id=995610", String.class))
                .isEqualTo("Other author");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commit_file_change WHERE id=995611", Long.class))
                .isZero();
    }

    @Test
    void shouldEraseAndExportThePersonsCommitSignerLoginAndKeepTheDiffContextOfTheirReviewComment() {
        databaseTestUtils.cleanDatabase();
        var provider = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITHUB, "https://signer.example.test");
        long otherProviderId = Objects.requireNonNull(IdentityProviderFixtures.provider(
                        providers, IdentityProviderType.GITLAB, "https://gitlab.signer.example.test")
                .getId());
        long providerId = Objects.requireNonNull(provider.getId());
        var signer = TestUserFactory.createUser(42L, "Signing-Target", provider);
        // A display name can be the login of somebody else.
        signer.setName("Signing-Third");
        var target = users.saveAndFlush(signer);
        var third = users.saveAndFlush(TestUserFactory.createUser(126L, "signing-third", provider));
        var other = users.saveAndFlush(TestUserFactory.createUser(84L, "signing-other", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String diffHunk = "@@ -1 +1 @@\n-old line\n+new line";
        // The seeder resolves no foreign keys, so the review comment is seeded without its review and thread.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("repository", Map.of("id", 996601L, "native_id", 996601L, "provider_id", providerId));
            rows.insert("repository", Map.of("id", 996607L, "native_id", 996607L, "provider_id", otherProviderId));
            // On another provider, the same login can belong to another person.
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996608L,
                            "repository_id",
                            996607L,
                            "sha",
                            "8".repeat(40),
                            "author_id",
                            target.getId(),
                            "signature_signer_login",
                            "signing-target"));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996602L,
                            "repository_id",
                            996601L,
                            "sha",
                            "d".repeat(40),
                            "author_id",
                            target.getId(),
                            // GitHub compares logins without case, so the signature still names the person.
                            "signature_signer_login",
                            "Signing-Target"));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996603L,
                            "repository_id",
                            996601L,
                            "sha",
                            "e".repeat(40),
                            "author_id",
                            other.getId(),
                            "committer_id",
                            target.getId(),
                            "signature_signer_login",
                            "signing-target"));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996604L,
                            "repository_id",
                            996601L,
                            "sha",
                            "f".repeat(40),
                            "author_id",
                            other.getId(),
                            "committer_id",
                            other.getId(),
                            "signature_signer_login",
                            "signing-other"));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996606L,
                            "repository_id",
                            996601L,
                            "sha",
                            "9".repeat(40),
                            "author_id",
                            target.getId(),
                            "committer_id",
                            other.getId(),
                            "signature_signer_login",
                            "signing-other"));
            // The person can also sign a commit that others wrote and committed.
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996609L,
                            "repository_id",
                            996601L,
                            "sha",
                            "7".repeat(40),
                            "author_id",
                            other.getId(),
                            "committer_id",
                            other.getId(),
                            "signature_signer_login",
                            "signing-TARGET"));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996610L,
                            "repository_id",
                            996607L,
                            "sha",
                            "6".repeat(40),
                            "signature_signer_login",
                            "signing-target"));
            rows.insert(
                    "git_commit",
                    Map.of(
                            "id",
                            996611L,
                            "repository_id",
                            996601L,
                            "sha",
                            "5".repeat(40),
                            "author_id",
                            other.getId(),
                            "signature_signer_login",
                            third.getLogin()));
            rows.insert(
                    "pull_request_review_comment",
                    Map.of(
                            "id",
                            996605L,
                            "native_id",
                            996605L,
                            "provider_id",
                            providerId,
                            "author_id",
                            target.getId(),
                            "body",
                            "Target review words",
                            "diff_hunk",
                            diffHunk));
        });

        var preview = service.preview(adminId, null, List.of(new PersonIdentity(providerId, "42", null)));
        var export = PersonDataBundles.of(
                        service,
                        Objects.requireNonNull(transactions.getTransactionManager()),
                        preview.request().getId())
                .path("stores");
        // The person's own signature exports. Another person who signed the person's commit is named by key only.
        assertThat(export.path("git_commit"))
                .extracting(
                        row -> row.path("id").asLong(),
                        row -> row.path("signature_signer_login").isNull()
                                ? null
                                : row.path("signature_signer_login").asString())
                .containsExactly(tuple(996602L, "Signing-Target"), tuple(996606L, null), tuple(996608L, null));
        assertThat(export.path("git_commit_committer"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("signature_signer_login").asString())
                        .isEqualTo("signing-target"));
        assertThat(export.toString()).doesNotContain("signing-other");
        service.requestErasure(preview.request().getId(), adminId, true, false);
        // The restriction empties the profile, and the sweep can do so before the erasure reads the commits.
        jdbc.update("UPDATE \"user\" SET login = 'erased:' || id, name = NULL WHERE id = ?", target.getId());
        ErasureFixtures.run(service, preview.request().getId());
        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);

        assertThat(jdbc.queryForList(
                        "SELECT signature_signer_login FROM git_commit WHERE id IN (996602, 996603, 996606, 996608, 996609)",
                        String.class))
                .containsOnlyNulls()
                .hasSize(5);
        assertThat(jdbc.queryForObject("SELECT signature_signer_login FROM git_commit WHERE id=996604", String.class))
                .isEqualTo("signing-other");
        assertThat(jdbc.queryForObject("SELECT signature_signer_login FROM git_commit WHERE id=996610", String.class))
                .as("the same login on another provider belongs to another person")
                .isEqualTo("signing-target");
        assertThat(jdbc.queryForObject("SELECT signature_signer_login FROM git_commit WHERE id=996611", String.class))
                .as("the name of the erased person is the login of another person")
                .isEqualTo("signing-third");
        assertThat(jdbc.queryForObject(
                        "SELECT author_id IS NULL AND body IS NULL AND diff_hunk=? FROM pull_request_review_comment"
                                + " WHERE id=996605",
                        Boolean.class,
                        diffHunk))
                .as("the review comment keeps the repository code that it points at")
                .isTrue();
    }
}
