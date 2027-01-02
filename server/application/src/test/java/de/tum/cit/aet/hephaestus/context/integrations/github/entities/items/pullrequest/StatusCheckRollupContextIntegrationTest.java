package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The checks of one commit of a pull request, one row for each. */
class StatusCheckRollupContextIntegrationTest extends BaseIntegrationTest {
    private static final String SHA = "a".repeat(40);
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long pull;

    @BeforeEach
    void pullRequest() {
        databaseTestUtils.cleanDatabase();
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var repository = new Repository();
        repository.setServerId(Objects.requireNonNull(github.getId()));
        repository.setNativeId(1L);
        repository.setName("checks");
        repository.setNameWithOwner("fixture/checks");
        repository.setHtmlUrl("https://github.com/fixture/checks");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        var work = new PullRequest();
        work.setServerId(repository.getServerId());
        work.setNativeId(1L);
        work.setNumber(1);
        work.setRepository(repositories.saveAndFlush(repository));
        work.setTitle("Check fixture");
        work.setState(GitHubWork.State.OPEN);
        work.setHeadRefOid(SHA);
        pull = Objects.requireNonNull(pulls.saveAndFlush(work).getId());
    }

    @Test
    void shouldReadBothKindsBackInTheirOrderWhenTheListChangesPlaces() {
        var build = new HeadCheckRuns.Run(
                "build",
                "GitHub Actions",
                "failure",
                true,
                "https://github.com/fixture/checks/runs/1",
                AT,
                AT.plusSeconds(60),
                new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.CHECK_RUN, "CR_1", 15368L, "completed", "failure"));
        var docs = new HeadCheckRuns.Run(
                "docs",
                null,
                "queued",
                false,
                null,
                null,
                null,
                new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.CHECK_RUN, "CR_2", null, "queued", null));
        var deployed = status("SC_1", "success", AT);
        var waiting = status("SC_2", "pending", AT);

        for (var runs : List.of(
                List.of(build, deployed, docs), List.of(waiting, docs, build, deployed), List.of(docs, waiting))) {
            var read = new HeadCheckRuns(SHA, runs, false, AT, HeadCheckRuns.AWAITING_APPROVAL);
            assertThat(observe(read)).isTrue();
            assertThat(stored()).isEqualTo(read);
        }
    }

    @Test
    void shouldRemoveTheChecksAndTakeNoOtherWhenTheAuthorIsErased() {
        var read = new HeadCheckRuns(SHA, List.of(status("SC_1", "success", AT)), true, AT, null);
        observe(read);

        jdbc.update("UPDATE github.pull_request SET authored_text_erased = TRUE WHERE id = ?", pull);

        assertThat(rows()).isZero();
        assertThat(stored()).isNull();
        assertThat(observe(read)).isFalse();
        refused("has no rollup for a check", "kind, node_id, name, status", "'CheckRun', 'CR_1', 'x', 'y'");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            ck_status_check_rollup_context_kind    | kind, node_id, name                     | 'CheckRun', 'CR_2', 'build'
            ck_status_check_rollup_context_kind    | kind, node_id, name, status, context    | 'CheckRun', 'CR_2', 'build', 'queued', 'build'
            ck_status_check_rollup_context_kind    | kind, node_id, context                  | 'StatusContext', 'SC_2', 'build'
            ck_status_check_rollup_context_kind    | kind, node_id, context, state, app_id   | 'StatusContext', 'SC_2', 'build', 'success', 1
            ck_status_check_rollup_context_kind    | kind, node_id, name, status             | 'Job', 'CR_2', 'build', 'queued'
            ck_status_check_rollup_context_node_id | kind, node_id, name, status             | 'CheckRun', ' ', 'build', 'queued'
            uq_status_check_rollup_context_node    | kind, node_id, name, status             | 'CheckRun', 'SC_1', 'build', 'queued'
            """)
    void shouldRefuseACheckThatGitHubCannotHaveSent(String constraint, String columns, String values) {
        observe(new HeadCheckRuns(SHA, List.of(status("SC_1", "success", AT)), true, AT, null));

        refused(constraint, columns, values);
        assertThat(rows()).isOne();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            ck_pull_request_rollup          | rollup_sha = repeat('a', 40)
            ck_pull_request_rollup_complete | rollup_sha = repeat('a', 40), rollup_complete = TRUE, rollup_observed_at = now(), rollup_awaiting_approval = TRUE
            """)
    void shouldRefuseAHalfReadOrAContradictoryList(String constraint, String change) {
        assertThatThrownBy(() -> jdbc.update("UPDATE github.pull_request SET " + change + " WHERE id = ?", pull))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    @Test
    void shouldNotMoveACheckToAPullRequestWithoutARollup() {
        observe(new HeadCheckRuns(SHA, List.of(status("SC_1", "success", AT)), true, AT, null));
        long other = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO github.pull_request (server_id, native_id, repository_id, number, title, state)
                SELECT server_id, 2, repository_id, 2, title, state FROM github.pull_request WHERE id = ? RETURNING id
                """, Long.class, pull));

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE github.status_check_rollup_context SET pull_request_id = ? WHERE pull_request_id = ?",
                        other,
                        pull))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("rollup");
    }

    private static HeadCheckRuns.Run status(String nodeId, String word, Instant at) {
        boolean ended = !word.equals("pending");
        return new HeadCheckRuns.Run(
                "ci/" + nodeId,
                null,
                word,
                ended,
                "https://ci.example.org/job",
                ended ? null : at,
                ended ? at : null,
                new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.COMMIT_STATUS, nodeId, null, word, null));
    }

    private boolean observe(HeadCheckRuns read) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> pulls.findById(pull).orElseThrow().observeHeadCheckRuns(read)));
    }

    private @Nullable HeadCheckRuns stored() {
        return pulls.findHeadCheckRuns(pull).orElse(null);
    }

    private int rows() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM github.status_check_rollup_context WHERE pull_request_id = ?",
                Integer.class,
                pull));
    }

    private void refused(String refusal, String columns, String values) {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO github.status_check_rollup_context (pull_request_id, position, " + columns
                                + ") VALUES (?, 1, " + values + ")",
                        pull))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(refusal);
    }
}
