package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCheckErasure;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ErasedPlanWords;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PersonBindings;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.InPlaceActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.BoardReviewRequesters;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class ReviewOperationPrivacyDatabaseTest {
    @Test
    void shouldExportOperationMetadataAndEraseOnlyTheSelectedActorsReferences() {
        var database = NativePracticeFixture.checkParent("prod");
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
            INSERT INTO account(id,display_name,status) VALUES(979200,'Other operator','ACTIVE');
            UPDATE review SET requested_by_id=978003,checks='{"private":"Other developer words"}'::jsonb,
              question='Is the new helper used?',question_sources='[{"id":"diff","digest":"d"}]'::jsonb
            WHERE id='00000000-0000-0000-0000-000000978011';
            INSERT INTO review_batch(id,workspace_id,kind,from_at,to_at,requested_by_account_id,confirmed_by_account_id)
            VALUES('00000000-0000-0000-0000-000000979201',978001,'github.pull_request',now()-interval '1 day',now(),978003,979200),
                  ('00000000-0000-0000-0000-000000979202',978001,'github.pull_request',now()-interval '1 day',now(),979200,978003),
                  ('00000000-0000-0000-0000-000000979203',978001,'github.pull_request',now()-interval '1 day',now(),979200,979200);
            INSERT INTO agreed_moment(id,workspace_id,destination,cause_id,due_at,delivered)
            VALUES ('00000000-0000-0000-0000-000000979204',978001,'review','schedule1',now(),false),
                   ('00000000-0000-0000-0000-000000979205',978001,'review','schedule2',now(),false);
            INSERT INTO review_schedule(id,workspace_id,kind,lookback_days,moment_id,created_by_account_id)
            VALUES('00000000-0000-0000-0000-000000979204',978001,'github.pull_request',1,'00000000-0000-0000-0000-000000979204',978003),
                  ('00000000-0000-0000-0000-000000979205',978001,'github.issue',1,'00000000-0000-0000-0000-000000979205',979200);
            """);
        var scope = new PersonScope(978003L, List.of(), List.of());
        var catalog = new PracticesPersonDataCatalog(
                new NamedParameterJdbcTemplate(source),
                JsonMapper.builder().build(),
                mock(FeedbackCopyCleanupCustody.class),
                mock(FeedbackCopyLocations.class),
                new PersonBindings(
                        mock(PersonIdentityResolver.class),
                        mock(AccountMembershipWorkspaces.class),
                        mock(SourceItems.class),
                        mock(BoardReviewRequesters.class),
                        mock(RecordedScmWork.class)),
                mock(FeedbackCheckErasure.class),
                mock(SlackDeliveries.class),
                new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class),
                mock(ConversationContextLocks.class),
                mock(OwnerScope.class),
                new InPlaceActorPlaces(jdbc),
                mock(ErasedPlanWords.class));
        var stores = catalog.contributors().stream()
                .filter(store ->
                        Set.of("review", "review_batch", "review_schedule").contains(store.store()))
                .toList();
        assertThat(stores)
                .extracting(store -> store.store())
                .containsExactlyInAnyOrder("review", "review_batch", "review_schedule");
        for (var store : stores) {
            var selection = store.select(scope);
            assertThat(PersonDataBundles.records(store, selection, scope))
                    .isNotEmpty()
                    .allSatisfy(row -> assertThat(row.toString()).doesNotContain("Other developer words"));
            assertThat(store.erase(selection, scope)).isEqualTo(selection.rows().size());
        }
        assertThat(jdbc.queryForObject(
                        "SELECT num_nonnulls(requested_by_id,question,question_sources)=0 FROM review WHERE id='00000000-0000-0000-0000-000000978011'",
                        Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForList("""
            SELECT COALESCE(requested_by_account_id::text,'null')||'|'||COALESCE(confirmed_by_account_id::text,'null')
              FROM review_batch WHERE id IN ('00000000-0000-0000-0000-000000979201','00000000-0000-0000-0000-000000979202','00000000-0000-0000-0000-000000979203') ORDER BY id
            """, String.class)).containsExactly("null|979200", "979200|null", "979200|979200");
        assertThat(jdbc.queryForList("""
            SELECT COALESCE(created_by_account_id::text,'null')||'|'||enabled
            FROM review_schedule WHERE id IN ('00000000-0000-0000-0000-000000979204','00000000-0000-0000-0000-000000979205') ORDER BY id
            """, String.class)).containsExactly("null|true", "979200|true");
        assertThat(jdbc.queryForObject(
                        "SELECT checks->>'private' FROM review WHERE id='00000000-0000-0000-0000-000000978011'",
                        String.class))
                .isEqualTo("Other developer words");

        // The question of a session is about the work of the people of the review, and no person asked it.
        jdbc.execute("""
            INSERT INTO review_person(workspace_id,review_id,account_id,role)
            VALUES(978001,'00000000-0000-0000-0000-000000978011',978003,'AUTHOR') ON CONFLICT DO NOTHING;
            UPDATE review SET cause_source='SESSION',cause_id='shared:5',question='Does the author handle this error?'
            WHERE id='00000000-0000-0000-0000-000000978011';
            """);
        var reviews = stores.stream()
                .filter(store -> store.store().equals("review"))
                .findFirst()
                .orElseThrow();
        var asked = reviews.select(scope);
        assertThat(PersonDataBundles.records(reviews, asked, scope))
                .singleElement()
                .satisfies(row -> assertThat(row.toString()).contains("Does the author handle this error?"));
        assertThat(reviews.erase(asked, scope)).isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT question IS NULL FROM review WHERE id='00000000-0000-0000-0000-000000978011'",
                        Boolean.class))
                .isTrue();
    }
}
