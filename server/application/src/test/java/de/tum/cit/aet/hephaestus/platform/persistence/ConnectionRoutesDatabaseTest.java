package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase.column;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ConnectionRoutesDatabaseTest {
    @Test
    void shouldPageAndClaimOnlyEventsOfTheBoundOrganization() throws Exception {
        var owner = PracticeDatabase.withHistory("prod");
        var app = PostgreSQLTestContainer.asApplication(owner);
        var other = NativeOrganization.otherApplication(owner);
        PracticeDatabase.execute(owner, """
            INSERT INTO item_event(id,workspace_id,item_id,name,pending_fence,found_by,pin_due_at)
            VALUES (gen_random_uuid(),992101,4,'edited','waiting','WEBHOOK',now())
            """);
        var page = "SELECT workspace_id FROM public.item_event_page(NULL,NULL,now(),true,100)";
        var claim =
                "SELECT workspace_id FROM public.claim_item_pins(now(),now()-interval '1 minute',now()+interval '1 hour',10)";
        assertThat(column(other, page)).isEmpty();
        assertThat(column(other, claim)).isEmpty();
        assertThat(column(app, page)).contains("992101");
        assertThat(column(app, claim)).containsExactly("992101");
        assertThat(column(app, claim)).isEmpty();
    }

    @Test
    void shouldRouteBothHostsWithinOneOrganizationBeforeAWorkspaceIsKnown() throws Exception {
        var owner = PracticeDatabase.withHistory("prod");
        var app = PostgreSQLTestContainer.asApplication(owner);
        var other = NativeOrganization.otherApplication(owner);
        var github = "SELECT workspace_id FROM public.workspaces_following('cutover/project','GITHUB')";
        var gitlab = "SELECT workspace_id FROM public.workspaces_following('other/active','GITLAB')";
        var items =
                "SELECT item_id FROM public.scm_item_places(ARRAY[992108,992109,992705]) WHERE present AND selected ORDER BY item_id";
        assertThat(column(app, items)).containsExactly("1", "2", "4");
        assertThat(column(other, items)).isEmpty();
        var credential = "SELECT public.scm_credential_is_active(992700, "
                + column(owner, "SELECT credentials_generation FROM connection WHERE id=992700")
                        .getFirst() + ")::text";
        assertThat(column(app, github)).containsExactly("992101");
        assertThat(column(app, gitlab)).containsExactly("992201");
        assertThat(column(app, credential)).containsExactly("true");
        assertThat(column(app, "SELECT workspace_id FROM public.workspaces_following('cutover/project','GITLAB')"))
                .isEmpty();
        assertThat(column(other, github)).isEmpty();
        assertThat(column(other, gitlab)).isEmpty();
        assertThat(column(other, credential)).containsExactly("false");
    }

    @Test
    void shouldNameTheOwnersOfARemovalOnlyToTheirOrganizationAndAnOrphanToEach() throws Exception {
        var owner = PracticeDatabase.withHistory("prod");
        var app = PostgreSQLTestContainer.asApplication(owner);
        var other = NativeOrganization.otherApplication(owner);
        PracticeDatabase.execute(owner, """
                INSERT INTO provider_resource_operation(id,identity_hash,kind,origin,resource_type,parent_id,resource_id,
                    state,created_at,updated_at,next_attempt_at,version,attempt_epoch,removal_attempts)
                SELECT id::uuid,id,'GITLAB','https://gitlab.com','PROJECT_HOOK','','1','PENDING',now(),now(),now(),0,0,0
                FROM unnest(ARRAY['00000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000002']) id;
                INSERT INTO provider_resource_operation_owner(workspace_id,connection_id,operation_id,
                    credentials_generation,lifecycle_generation,connection_version)
                SELECT workspace_id,id,'00000000-0000-0000-0000-000000000001',0,0,0 FROM connection WHERE id=992700
                """);
        var held = "SELECT connection_id FROM public.operation_owners("
                + "ARRAY(SELECT id FROM provider_resource_operation))";
        var open = "SELECT resource.id FROM provider_resource_operation resource"
                + " WHERE public.provider_resource_is_own_or_orphan(resource.id) ORDER BY resource.id";
        assertThat(column(app, held)).containsExactly("992700");
        assertThat(column(other, held)).isEmpty();
        assertThat(column(app, open))
                .containsExactly("00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000002");
        assertThat(column(other, open)).containsExactly("00000000-0000-0000-0000-000000000002");
    }

    @Test
    void shouldNameTheWorkspacesOfAnOldKeyOnlyToTheirOrganization() throws Exception {
        var owner = PracticeDatabase.withHistory("prod");
        PracticeDatabase.execute(owner, """
                UPDATE connection SET credentials_encrypted='\\x01', credentials_alg='AES', credentials_key_version=1,
                    credentials_reencryption_failed_at=NULL WHERE id=992700
                """);
        var workspace = column(owner, "SELECT workspace_id FROM connection WHERE id=992700");
        var old = "SELECT workspace_id FROM public.workspaces_to_reencrypt(2)";
        assertThat(column(PostgreSQLTestContainer.asApplication(owner), old)).containsAll(workspace);
        assertThat(column(NativeOrganization.otherApplication(owner), old)).isEmpty();
    }

    @Test
    void shouldKeepATeamForAWorkspaceOnlyInItsOrganization() throws Exception {
        var owner = PracticeDatabase.withHistory("prod");
        PracticeDatabase.execute(owner, """
                INSERT INTO github.team(id,native_id,server_id,organization_missing_since) VALUES (77,77,992102,now());
                INSERT INTO github.workspace_team(workspace_id,team_id,hidden) VALUES (992101,77,true)
                """);
        var awaits = "SELECT github.team_awaits_sync(77)";
        assertThat(column(PostgreSQLTestContainer.asApplication(owner), awaits)).containsExactly("t");
        assertThat(column(NativeOrganization.otherApplication(owner), awaits)).containsExactly("f");
    }
}
