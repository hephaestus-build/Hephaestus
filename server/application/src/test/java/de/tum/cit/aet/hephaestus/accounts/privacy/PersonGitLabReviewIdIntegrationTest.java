package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class PersonGitLabReviewIdIntegrationTest extends BaseIntegrationTest {
    private static final long REVIEWER = 4242L;
    private static final long MERGE_REQUEST = 777L;
    private static final String DISCUSSION = "gid://gitlab/Discussion/6209a";

    @Autowired
    private EntityManager entities;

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
    void shouldRemoveTheErasedReviewersLinksAndKeepTheDecisionsAndTheColleaguesRows() {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.review-id.example.test"));
        long serverId = Objects.requireNonNull(provider.getId());
        var reviewer = users.saveAndFlush(TestUserFactory.createUser(REVIEWER, "review-id-target", provider));
        var colleague = users.saveAndFlush(TestUserFactory.createUser(4343L, "review-id-colleague", provider));
        var gitHub = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://github.review-id.example.test"));
        var gitHubReviewer = users.saveAndFlush(TestUserFactory.createUser(REVIEWER, "review-id-target", gitHub));
        long gitHubId = Objects.requireNonNull(gitHub.getId());
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        transactions.executeWithoutResult(status -> {
            var project = new Project();
            project.setNativeId(123L);
            project.setServerId(serverId);
            project.setPathWithNamespace("course/app");
            entities.persist(project);
            var request = new MergeRequest();
            request.setNativeId(MERGE_REQUEST);
            request.setServerId(serverId);
            request.setProject(project);
            request.setIid(5);
            request.setTitle("Add tests");
            request.setState(MergeRequest.State.OPENED);
            request.setCreatedAt(Instant.now());
            request.setUpdatedAt(Instant.now());
            request.setApproved(true);
            request.setChangesRequested(true);
            entities.persist(request);
            approve(request, reviewer);
            approve(request, colleague);
            var changes = new Reviewer(request, reviewer);
            changes.setState(Reviewer.State.REQUESTED_CHANGES);
            entities.persist(changes);
            var asked = new Reviewer(request, colleague);
            asked.setRequestedBy(reviewer);
            entities.persist(asked);
            var discussion = Discussion.on(request);
            discussion.setNativeId(DISCUSSION);
            discussion.setResolvedBy(reviewer);
            discussion.setCreatedAt(Instant.now());
            discussion.setUpdatedAt(Instant.now());
            entities.persist(discussion);
            var note = new Note();
            note.setNativeId(6209L);
            note.setServerId(serverId);
            note.setWork(request);
            note.setDiscussion(discussion);
            note.setNewPath("Test.java");
            note.setNewLine(1);
            note.setAuthor(reviewer);
            note.setBody("Please cover zero");
            note.setCreatedAt(Instant.now());
            note.setUpdatedAt(Instant.now());
            entities.persist(note);
        });
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            new SchemaRowSeeder(jdbc)
                    .insert("github.review", review(996905L, 996905L, gitHubId, gitHubReviewer.getId(), "APPROVED"));
        });

        var preview = service.preview(
                adminId,
                null,
                List.of(new PersonIdentity(serverId, "4242", null), new PersonIdentity(gitHubId, "4242", null)));
        service.requestErasure(preview.request().getId(), adminId, true, false);
        service.run(preview.request().getId());
        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForList("SELECT user_id FROM gitlab.approval", Long.class))
                .containsExactly(colleague.getId());
        assertThat(jdbc.queryForList("SELECT user_id FROM gitlab.reviewer WHERE requested_by_id IS NULL", Long.class))
                .as("the colleague is still asked, and nothing says by whom")
                .containsExactly(colleague.getId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM gitlab.reviewer", Long.class))
                .isOne();
        assertThat(jdbc.queryForMap(
                        "SELECT approved, changes_requested FROM gitlab.merge_request WHERE native_id=?",
                        MERGE_REQUEST))
                .as("what GitLab decided stands, and nothing says who decided it")
                .containsEntry("approved", true)
                .containsEntry("changes_requested", true);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM gitlab.note WHERE native_id=6209 AND author_id IS NULL"
                                + " AND authored_text_erased AND coalesce(body,'')=''",
                        Long.class))
                .isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM gitlab.discussion WHERE native_id=? AND resolved_by_id IS NULL",
                        Long.class,
                        DISCUSSION))
                .isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT native_id FROM github.review WHERE id=996905 AND author_id IS NULL", Long.class))
                .isEqualTo(996905L);
    }

    private void approve(MergeRequest request, ProviderUser user) {
        var approval = new Approval();
        approval.setMergeRequest(request);
        approval.setUser(user);
        entities.persist(approval);
    }

    private static Map<String, Object> review(long id, long nativeId, long serverId, Long author, String state) {
        return Map.of("id", id, "native_id", nativeId, "server_id", serverId, "author_id", author, "state", state);
    }
}
