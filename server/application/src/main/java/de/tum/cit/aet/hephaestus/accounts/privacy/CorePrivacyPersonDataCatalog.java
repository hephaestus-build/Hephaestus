package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ResearchRecoverySubjects;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    "event_publication",
    CorePrivacyPersonDataCatalog.PRIVACY_JOURNAL
})
public class CorePrivacyPersonDataCatalog implements PersonDataCatalog {
    static final String PRIVACY_JOURNAL = "privacy_journal";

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
         OR (t.event_type = 'de.tum.cit.aet.hephaestus.reviews.triggers.events.BotCommandReceivedEvent' AND EXISTS (
            SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))
                AS author("serverId" text, subject text, "teamId" text)
            WHERE author."serverId" = t.serialized_event::jsonb ->> 'serverId'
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
                        .filter(provider -> provider.id() == identity.serverId())
                        .map(provider -> new PersonDataRecovery.NativeIdentity(
                                provider.type(), provider.id(), identity.subject(), identity.teamId())))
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
                        // A bucket can start with its organization, so only the end of the key is fixed.
                        "right(t.id, length(':acct:' || CAST(:account AS text))) = ':acct:' || CAST(:account AS text)",
                        "id,expires_at",
                        "id",
                        ""),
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
                                AS p("providerType" text, "serverId" bigint, subject text, "teamId" text)
                            WHERE EXISTS (
                                SELECT 1 FROM jsonb_to_recordset(COALESCE(t.refs->'identities', '[]'::jsonb))
                                    AS r("providerType" text, "serverId" bigint, subject text, "teamId" text)
                                WHERE (r."providerType", r."serverId", r.subject) =
                                      (p."providerType", p."serverId", p.subject)
                                  AND r."teamId" IS NOT DISTINCT FROM p."teamId"
                            ) OR (t.kind = 'SLACK_PARTICIPANT_WITHDRAWN' AND p."providerType" = 'SLACK'
                                  AND t.refs->'slackUserIds' @> to_jsonb(p.subject)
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
                        "id,account_id,server_id,provider_user_key,provider_team_id,identifier,linked_at,linked_via,last_login_at,disabled_at",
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
                });
    }
}
