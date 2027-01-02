package de.tum.cit.aet.hephaestus.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlanUpdates;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Touch;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.plans.goals.Goals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceOnItem;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceRepository;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Whose feedback preferences the shared session of an item gets. */
class FeedbackPreferencesOnItemIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String SHORT = "Give me one sentence";

    @Autowired
    private Goals goals;

    @Autowired
    private Profiles profiles;

    @Autowired
    private FeedbackPreferenceRepository preferences;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    /** Reads and writes the rows of every workspace and person, which the application cannot. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private Scenario scenario;
    private long ws;
    private long item;
    private long author;

    @BeforeEach
    void setUpReviewedPullRequest() {
        scenario = monitored.of(data.scenario());
        ws = scenario.workspace().getId();
        item = scenario.item().getId();
        author = active(Objects.requireNonNull(scenario.account().getId()));
        var review = data.requestedReview(scenario, ReviewStatus.COMPLETE, author);
        owner.update(
                "INSERT INTO review_person(workspace_id,review_id,account_id,role) VALUES (?,?,?,'AUTHOR')",
                ws,
                review.getId(),
                author);
        prefer(author, null, null, SHORT);
    }

    @Test
    void shouldGiveTheAuthorsWordsThatApplyToThisItemAndNothingElseOfTheProfile() {
        owner.update("""
                WITH entry AS (
                    INSERT INTO learning_entry(workspace_id,kind,key,state,current_version_id)
                    VALUES (?,'PRACTICE','small-change','ACTIVE',
                            nextval(pg_get_serial_sequence('learning_entry_version','id')))
                    RETURNING id,workspace_id,current_version_id)
                INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,number,name,summary,published_at)
                SELECT current_version_id,workspace_id,id,1,'Small change','Keep it small.',now() FROM entry
                """, ws);
        prefer(author, "practice", "small-change", "Show me an example");
        prefer(author, "item", Long.toString(item), "Be brief here");
        prefer(author, "practice", "a-practice-of-another-workspace", "Elsewhere");
        prefer(author, "item", Long.toString(item + 1), "On other work");
        goals.saveFromSession(ws, author, null, "goal", "Write smaller tests", "active");

        assertThat(given())
                .extracting(FeedbackPreferenceOnItem::practice, FeedbackPreferenceOnItem::words)
                .containsExactlyInAnyOrder(
                        tuple(null, SHORT), tuple("Small change", "Show me an example"), tuple(null, "Be brief here"));
    }

    @Test
    void shouldGiveTheWordsOfWhomThePlanNamesAndOfWhoWroteToHephaestusAndOfNobodyElse() {
        long reviewer = linked(member());
        long writer = linked(member());
        long bystander = linked(member());
        for (long person : List.of(reviewer, writer, bystander)) prefer(person, null, null, "Words of " + person);
        assertThat(given()).extracting(FeedbackPreferenceOnItem::words).containsExactly(SHORT);

        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-1",
                "A",
                List.of(PlanUpdates.said(UUID.randomUUID(), Told.onWork(People.person(reviewer)))));
        wrote(writer);

        assertThat(given())
                .extracting(FeedbackPreferenceOnItem::words)
                .containsExactlyInAnyOrder(SHORT, "Words of " + reviewer, "Words of " + writer);
    }

    @Test
    void shouldGiveWhatThePersonWantsNow() {
        prefer(author, null, null, "With an example");
        assertThat(given()).extracting(FeedbackPreferenceOnItem::words).containsExactly("With an example");

        profiles.removePreferenceFromSession(author, null, null);
        assertThat(given()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE identity SET disabled_at = now() WHERE account_id = ?",
                "DELETE FROM identity WHERE account_id = ?",
                "UPDATE account SET status = 'BLOCKED' WHERE id = ?",
                "UPDATE membership SET left_at = now() WHERE account_id = ?"
            })
    void shouldGiveNothingOfSomebodyWhoIsNoLinkedMember(String change) {
        assertThat(given()).hasSize(1);
        assertThat(owner.update(change, author)).isOne();
        assertThat(given()).isEmpty();
    }

    @Test
    void shouldGiveNothingForARemovedItem() {
        assertThat(owner.update("UPDATE item SET removed_at = now() WHERE id = ?", item))
                .isOne();
        assertThat(given()).isEmpty();
    }

    @Test
    void shouldGiveAnotherWorkspaceNothing() {
        var other = monitored.of(data.scenario());
        long elsewhere = other.workspace().getId();
        // The same person is a member there, and nobody addresses them on that item.
        owner.update(
                "INSERT INTO membership(organization_id,workspace_id,account_id) VALUES ((SELECT organization_id"
                        + " FROM workspace WHERE id=?),?,?)",
                elsewhere,
                elsewhere,
                author);

        assertThat(profiles.feedbackPreferencesOn(elsewhere, item)).isEmpty();
        assertThat(profiles.feedbackPreferencesOn(elsewhere, other.item().getId()))
                .isEmpty();
        assertThatThrownBy(() -> transactions.execute(_ -> {
                    owners.keepWorkspaceJob(elsewhere);
                    return preferences.onItem(ws, item);
                }))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("No matching workspace is bound");
        assertThatThrownBy(() -> preferences.onItem(ws, item))
                .as("no workspace is bound")
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void shouldGiveNothingOfAPersonOfAnotherOrganization() {
        // They have no identity here: a foreign key refuses an identity of the tool of another organization.
        long foreign = Objects.requireNonNull(owner.queryForObject("SELECT max(id) + 1000 FROM account", Long.class));
        long organization =
                Objects.requireNonNull(owner.queryForObject("SELECT max(id) + 1000 FROM organization", Long.class));
        owner.update(
                "INSERT INTO organization(id,name,host) VALUES (?,'Other',?)",
                organization,
                "other-" + organization + ".example.test");
        owner.update(
                "INSERT INTO account(organization_id,id,display_name) VALUES (?,?,'Somebody else')",
                organization,
                foreign);
        owner.update(
                "INSERT INTO feedback_preference(id,account_id,words) VALUES (gen_random_uuid(),?,'Foreign')", foreign);
        wrote(foreign);

        assertThat(given()).extracting(FeedbackPreferenceOnItem::words).containsExactly(SHORT);
    }

    private List<FeedbackPreferenceOnItem> given() {
        return profiles.feedbackPreferencesOn(ws, item);
    }

    private void prefer(long account, @Nullable String kind, @Nullable String target, String words) {
        profiles.savePreferenceFromSession(
                account, kind, target, UUID.randomUUID().toString(), words);
    }

    private long active(long account) {
        assertThat(owner.update("UPDATE account SET status='ACTIVE' WHERE id=?", account))
                .isOne();
        return account;
    }

    private long member() {
        return active(Objects.requireNonNull(data.member(ws).getId()));
    }

    private long linked(long account) {
        owner.update("""
                INSERT INTO identity(organization_id,id,account_id,server_id,provider_user_key,linked_via)
                SELECT organization_id,(SELECT max(id) + 1 FROM identity),id,?,?,'SIGN_IN' FROM account WHERE id=?
                """, scenario.item().getServerId(), "linked-" + account, account);
        return account;
    }

    private void wrote(long account) {
        owner.update("""
                INSERT INTO item_news_head(item_id,workspace_id,n,revision) VALUES (?,?,0,'A') ON CONFLICT DO NOTHING
                """, item, ws);
        owner.update("""
                INSERT INTO item_news(item_id,workspace_id,n,news_id,what,touches,stops)
                VALUES (?,?,1000,'question','comment_added',ARRAY['thread:9',?],'ONCE')
                """, item, ws, Touch.person(account));
    }
}
