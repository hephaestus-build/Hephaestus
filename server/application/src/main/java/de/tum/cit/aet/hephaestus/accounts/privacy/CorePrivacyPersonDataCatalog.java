package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ResearchRecoverySubjects;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "auth_rate_limit_bucket",
    "passkey_credential",
    "passkey_challenge",
    "passkey_recovery_code",
    "account_feature",
    "account_public_activity_hidden_by_default",
    "identity",
    "issued_jwt",
    "client_session",
    "client_sign_in_handoff",
    "mcp_client_grant",
    "account_export",
    "consent_decision",
    "auth_event",
    "config_audit_event",
    "config_audit_event_acting_account",
    "config_audit_event_membership_subject",
    "event_publication",
    CorePrivacyPersonDataCatalog.REQUEST,
    "person_data_request_administration",
    "person_data_store_administration",
    CorePrivacyPersonDataCatalog.PRIVACY_JOURNAL,
    "identity_restriction"
})
public class CorePrivacyPersonDataCatalog implements PersonDataCatalog {
    static final String PRIVACY_JOURNAL = "privacy_journal";

    /** Holds the requests about a person, the one that selects it included. */
    static final String REQUEST = "person_data_request";

    /**
     * The stored events that go with the person: addressed to their account, about their exact identity, or a review
     * command that they wrote. The command names its author by provider and native id only, so an identity with a team
     * is never its author. Accounts cannot use the event's class, so its name stands here.
     */
    private static final String PUBLICATION_OF_PERSON = """
        (t.serialized_event::jsonb ->> 'accountId' = CAST(:account AS text)
         OR t.serialized_event::jsonb ->> 'recipientAccountId' = CAST(:account AS text)
         OR EXISTS (
            SELECT 1 FROM jsonb_array_elements(CAST(:identities AS jsonb)) AS identity(value)
            WHERE identity.value = t.serialized_event::jsonb -> 'subjectIdentity'
         )
         OR (t.event_type = 'de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent' AND EXISTS (
            SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))
                AS author("providerId" text, subject text, "teamId" text)
            WHERE author."providerId" = t.serialized_event::jsonb ->> 'providerId'
              AND author.subject = t.serialized_event::jsonb ->> 'authorNativeId'
              AND author."teamId" IS NULL
         )))
        """;

    /** The role-change notices that name the person. One to somebody else stays, without the person's ids. */
    private static final String PUBLICATION_NAMING_PERSON = """
        (t.serialized_event::jsonb #>> '{change,accountId}' = CAST(:account AS text)
         OR t.serialized_event::jsonb #>> '{change,actorAccountId}' = CAST(:account AS text))
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonIdentityResolver identities;
    private final Optional<ResearchRecoverySubjects> researchSubjects;

    private List<PersonDataRecovery.NativeIdentity> nativeTargets(PersonScope scope) {
        if (scope.identities().isEmpty()) return List.of();
        var providers = identities.providersOf(scope);
        return scope.identities().stream()
                .flatMap(identity -> providers.stream()
                        .filter(provider -> provider.id() == identity.providerId())
                        .map(provider -> new PersonDataRecovery.NativeIdentity(
                                provider.type(), provider.serverUrl(), identity.subject(), identity.teamId())))
                .toList();
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "auth_rate_limit_bucket",
                        "auth_rate_limit_bucket",
                        "split_part(t.id,':',2)='acct' AND split_part(t.id,':',3)=CAST(:account AS text)",
                        "id,expires_at",
                        "id",
                        ""),
                new PersonDataStoreAdministrationContributor(jdbc, mapper),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        PRIVACY_JOURNAL,
                        PRIVACY_JOURNAL,
                        """
                        t.refs->>'accountId' = CAST(:account AS text)
                        OR (t.kind = 'RESEARCH_DATASET_RELEASED' AND t.entry_id = ANY(:researchReleases))
                        OR EXISTS (
                            SELECT 1 FROM jsonb_to_recordset(CAST(:nativeTargets AS jsonb))
                                AS p("providerType" text, "serverUrl" text, subject text, "teamId" text)
                            WHERE EXISTS (
                                SELECT 1 FROM jsonb_to_recordset(COALESCE(t.refs->'identities', '[]'::jsonb))
                                    AS r("providerType" text, "serverUrl" text, subject text, "teamId" text)
                                WHERE (r."providerType", r."serverUrl", r.subject) =
                                      (p."providerType", p."serverUrl", p.subject)
                                  AND r."teamId" IS NOT DISTINCT FROM p."teamId"
                            ) OR (t.kind = 'SLACK_PARTICIPANT_WITHDRAWN' AND p."providerType" = 'SLACK'
                                  AND p."serverUrl" = 'https://slack.com'
                                  AND (t.refs->'slackUserIds' @> to_jsonb(p.subject)
                                       OR p.subject = t.refs->>'slackUserId')
                                  AND p."teamId" = t.refs->>'slackTeamId')
                        )
                        """,
                        "entry_id,kind,recorded_at",
                        "entry_id",
                        "") {
                    @Override
                    public PersonDataSelection select(PersonScope scope) {
                        return selectUsing(journalBindings(scope));
                    }

                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        return exportMatchingScope(selection, journalBindings(frozenScope));
                    }

                    private Map<String, Object> journalBindings(PersonScope scope) {
                        var bindings = new HashMap<>(JdbcPersonDataStore.parameters(scope, mapper));
                        bindings.put("nativeTargets", mapper.writeValueAsString(nativeTargets(scope)));
                        var accountId = scope.accountId();
                        var releases = accountId == null
                                ? List.<UUID>of()
                                : researchSubjects
                                        .map(subjects -> subjects.releasesFor(accountId))
                                        .orElseGet(List::of);
                        bindings.put("researchReleases", new SqlArrayValue("uuid", releases.toArray()));
                        return bindings;
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        // Recovery still needs the fact until the backups that can undo it expire.
                        return 0L;
                    }

                    // Every fact stays, for the reason that erase gives.
                    @Override
                    public PersonDataSelection left(PersonScope person) {
                        return new PersonDataSelection(List.of());
                    }

                    @Override
                    public boolean selectionMustStayUnchanged() {
                        return false;
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "passkey_credential",
                        "passkey_credential",
                        "t.account_id = :account",
                        "id,account_id",
                        "id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "passkey_challenge",
                        "passkey_challenge",
                        "t.account_id = :account",
                        "id,account_id,purpose,expires_at",
                        "id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "passkey_recovery_code",
                        "passkey_recovery_code",
                        "t.account_id = :account",
                        "account_id",
                        "hash",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "account_feature",
                        "account_feature",
                        "t.account_id = :account",
                        "account_id,flag,enabled_at",
                        "account_id,flag",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "account_public_activity_hidden_by_default",
                        "account_public_activity_hidden_by_default",
                        "t.account_id = :account",
                        "account_id",
                        "account_id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "identity",
                        "identity",
                        "t.account_id = :account",
                        "id,account_id,provider_id,provider_user_key,provider_team_id,identifier,linked_at,linked_via,last_login_at,disabled_at",
                        "id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "issued_jwt",
                        "issued_jwt",
                        "t.account_id = :account",
                        "jti,account_id,issued_at,expires_at,revoked_at,revoked_reason,user_agent,ip_inet",
                        "jti",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "client_session",
                        "client_session",
                        "t.account_id = :account",
                        "id,account_id,client_kind,client_id,device_label,session_expires_at,auth_time,created_at,rotated_at,revoked_at,revoked_reason",
                        "id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "client_sign_in_handoff",
                        "client_sign_in_handoff",
                        "t.account_id = :account",
                        "account_id,client_kind,client_id,redirect_uri,session_expires_at,auth_time,expires_at,consumed_at,created_at",
                        "code_hash",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "mcp_client_grant",
                        "mcp_client_grant",
                        "t.account_id = :account",
                        "id,workspace_id,account_id,client_id,client_name,redirect_uri,resource,scopes,status,created_at,"
                                + "approved_at,ended_at,passkey_verified_at,passkey_credential_id,last_used_at",
                        "id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "account_export",
                        "account_export",
                        "t.account_id = :account",
                        "id,account_id,status,requested_at,completed_at,expires_at",
                        "id",
                        "") {
                    @Override
                    protected String eraseStatement(String where) {
                        // See "Account export locks" in docs/contributor/transactions.mdx.
                        return """
                                WITH locked AS MATERIALIZED (
                                    SELECT t.id FROM account_export t WHERE %s ORDER BY t.id FOR UPDATE OF t
                                )
                                """.formatted(where) + super.eraseStatement("t.id IN (SELECT id FROM locked)");
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "consent_decision",
                        "consent_decision",
                        "t.account_id = :account",
                        "id,account_id,purpose,granted,occurred_at,mechanism,notice_version,research_organization",
                        "id",
                        "account_id=NULL"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "auth_event",
                        "auth_event",
                        "t.account_id = :account OR t.acting_account_id = :account OR"
                                + " t.viewed_account_id=:account OR t.viewed_actor_id = ANY(:users)",
                        "id,occurred_at,event_type,result,failure_reason,provider_id,workspace_id,ip_inet,user_agent",
                        "id,occurred_at",
                        "ip_inet=NULL,user_agent=NULL,details=NULL,account_id=CASE WHEN"
                                + " account_id=:account THEN NULL ELSE account_id"
                                + " END,acting_account_id=CASE WHEN acting_account_id=:account THEN"
                                + " NULL ELSE acting_account_id END,viewed_actor_id=CASE WHEN"
                                + " viewed_account_id=:account OR viewed_actor_id=ANY(:users) THEN NULL"
                                + " ELSE viewed_actor_id END,viewed_account_id=CASE WHEN"
                                + " viewed_account_id=:account THEN NULL ELSE viewed_account_id END") {
                    // The address and browser of an event belong to whoever made the request: an admin who blocked
                    // the person, or a viewer of their page. A person export shows them only for the person's own
                    // requests.
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        long account = Objects.requireNonNullElse(frozenScope.accountId(), -1L);
                        String own = "COALESCE(t.acting_account_id,t.account_id)=" + account;
                        return querySelected(
                                        "jsonb_build_object('id',t.id,'occurred_at',t.occurred_at,'event_type',"
                                                + "t.event_type,'result',t.result,'failure_reason',t.failure_reason,"
                                                + "'provider_id',t.provider_id,'workspace_id',t.workspace_id,"
                                                + "'ip_inet',CASE WHEN " + own + " THEN t.ip_inet END,"
                                                + "'user_agent',CASE WHEN " + own + " THEN t.user_agent END)::text",
                                        "auth_event t",
                                        selection)
                                .stream()
                                .sorted(Comparator.comparing(
                                        row -> row.path("id").asString()))
                                .toList();
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "config_audit_event",
                        "config_audit_event",
                        "t.actor_account_id = :account",
                        "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                        "id",
                        "actor_account_id=NULL,old_value=NULL,new_value=NULL"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "config_audit_event_acting_account",
                        "config_audit_event",
                        "t.acting_account_id = :account",
                        "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                        "id",
                        "acting_account_id=NULL,old_value=NULL,new_value=NULL"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "config_audit_event_membership_subject",
                        "config_audit_event",
                        "(t.entity_type='WORKSPACE_ROLE' AND t.entity_id=CAST(:account AS text)) OR"
                                + " (t.entity_type='ACTIVITY_AUTOMATION' AND t.entity_id IN (SELECT"
                                + " u::text FROM unnest(:users) u))",
                        "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys,old_value,new_value",
                        "id",
                        "entity_id='ERASED'"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "event_publication",
                        "event_publication",
                        PUBLICATION_OF_PERSON + " OR " + PUBLICATION_NAMING_PERSON,
                        "id,event_type,publication_date,completion_date,status",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        var bindings = parameters(frozenScope, mapper);
                        int removed =
                                jdbc.update("DELETE FROM event_publication t WHERE " + PUBLICATION_OF_PERSON, bindings);
                        int anonymized = jdbc.update("""
                            UPDATE event_publication t SET serialized_event = jsonb_set(t.serialized_event::jsonb,
                                '{change}', redact_role_change(t.serialized_event::jsonb -> 'change', :account))::text
                            WHERE
                            """ + PUBLICATION_NAMING_PERSON, bindings);
                        return (long) removed + anonymized;
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        REQUEST,
                        "person_data_request",
                        "t.scope_json IS NOT NULL AND"
                                + " ((t.scope_json::jsonb)->>'accountId'=CAST(:account AS text) OR"
                                + " EXISTS(SELECT 1 FROM"
                                + " jsonb_array_elements((t.scope_json::jsonb)->'identities') stored"
                                + " JOIN jsonb_array_elements(CAST(:identities AS jsonb)) chosen ON"
                                + " stored=chosen))",
                        // Not counts_json: a preview also counts the rows at other addresses, which only an erasure may
                        // use.
                        "id,state,created_at,expires_at,completed_at,completed_json,failure_code",
                        "id",
                        "scope_json=CASE WHEN state IN ('ERASING','FAILED') THEN scope_json"
                                + " END,selections_json=CASE WHEN state IN ('ERASING','FAILED') THEN"
                                + " selections_json END") {
                    // An open erasure, such as the one that asks, needs its scope until it is complete.
                    @Override
                    public PersonDataSelection left(PersonScope person) {
                        return selectAlso(person, "t.state NOT IN ('ERASING','FAILED')");
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "person_data_request_administration",
                        "person_data_request",
                        "t.administrator_account_id=:account",
                        "id,administrator_account_id,state,created_at,expires_at,completed_at",
                        "id,administrator_account_id",
                        "administrator_account_id=NULL,version=version+1"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "identity_restriction",
                        "identity_restriction",
                        "EXISTS(SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))"
                                + " i(\"providerId\" bigint,subject text,\"teamId\" text) WHERE"
                                + " i.\"providerId\"=t.provider_id AND i.subject=t.provider_user_key"
                                + " AND COALESCE(i.\"teamId\",'')=t.provider_team_id)",
                        "id,provider_id,provider_user_key,provider_team_id,kind",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        return 0;
                    }

                    // The restriction keeps out new data of the person, and the request releases it when it is
                    // complete.
                    @Override
                    public PersonDataSelection left(PersonScope person) {
                        return new PersonDataSelection(List.of());
                    }
                });
    }
}
