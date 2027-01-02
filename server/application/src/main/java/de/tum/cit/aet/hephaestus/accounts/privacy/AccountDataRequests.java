package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Repository
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance-admin rights requests intentionally span workspaces")
@Transactional(readOnly = true)
class AccountDataRequests implements PersonDataRequestRepository {
    private static final RowMapper<UUID> REQUEST_ID = (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class));

    private final EntityManager entities;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    @Override
    public PersonDataRequest create() {
        return new StoredPersonDataRequest();
    }

    @Override
    public Optional<PersonDataRequest> findById(UUID id) {
        return Optional.ofNullable(entities.find(StoredPersonDataRequest.class, id));
    }

    @Override
    public Optional<PersonDataRequest> lock(UUID id) {
        return Optional.ofNullable(entities.createQuery(
                        "select r from PersonDataRequest r where r.id = :id", StoredPersonDataRequest.class)
                .setParameter("id", id)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getSingleResultOrNull());
    }

    @Override
    @Transactional
    public PersonDataRequest saveAndFlush(PersonDataRequest request) {
        var saved = entities.merge(request);
        entities.flush();
        return saved;
    }

    @Override
    public List<UUID> dueForErasure() {
        return jdbc.query("""
            SELECT id FROM person_data_request
            WHERE state = 'ERASING' AND (next_check_at IS NULL OR next_check_at <= clock_timestamp())
            ORDER BY created_at LIMIT 10
            """, REQUEST_ID);
    }

    @Override
    public List<UUID> findInterruptedForPerson(@Nullable Long accountId, String identitiesJson) {
        return named.query(
                """
            SELECT id FROM person_data_request
            WHERE state IN ('ERASING','FAILED') AND scope_json IS NOT NULL
              AND ((scope_json::jsonb)->>'accountId'=CAST(:account AS text)
                OR EXISTS (SELECT 1 FROM jsonb_array_elements((scope_json::jsonb)->'identities') stored
                  JOIN jsonb_array_elements(CAST(:identities AS jsonb)) chosen ON stored=chosen))
            ORDER BY created_at
            """,
                new MapSqlParameterSource("account", accountId).addValue("identities", identitiesJson),
                REQUEST_ID);
    }

    @Override
    public Optional<Admission> admission(UUID id) {
        return jdbc
                .query(
                        "SELECT state,scope_json FROM person_data_request WHERE id=?",
                        (rs, row) -> new Admission(Objects.requireNonNull(rs.getString(1)), rs.getString(2)),
                        id)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<StepAdmission> stepAdmission(UUID id) {
        return jdbc
                .query(
                        "SELECT administrator_account_id,scope_json FROM person_data_request WHERE"
                                + " id=? AND state='ERASING'",
                        (rs, row) -> new StepAdmission(rs.getObject(1, Long.class), rs.getString(2)),
                        id)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Long> administratorOfErasure(UUID id) {
        return jdbc
                .query(
                        "SELECT administrator_account_id FROM person_data_request WHERE id=? AND"
                                + " state='ERASING' AND administrator_account_id IS NOT NULL",
                        (rs, row) -> rs.getLong(1),
                        id)
                .stream()
                .findFirst();
    }

    @Override
    public boolean hasOtherErasure(UUID id, long accountId) {
        Boolean busy = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM person_data_request WHERE id<>? AND state"
                        + " IN ('ERASING','FAILED') AND scope_json IS NOT NULL AND"
                        + " (scope_json::jsonb)->>'accountId'=?)",
                Boolean.class,
                id,
                Long.toString(accountId));
        return Boolean.TRUE.equals(busy);
    }

    @Override
    public List<UUID> lockActive(long accountId) {
        return jdbc.query("""
                SELECT id FROM person_data_request WHERE state IN ('ERASING','FAILED')
                AND scope_json IS NOT NULL AND (scope_json::jsonb)->>'accountId'=?
                ORDER BY created_at FOR UPDATE
                """, REQUEST_ID, Long.toString(accountId));
    }

    @Override
    @Transactional
    public void expirePreviews() {
        jdbc.update("UPDATE person_data_request SET"
                + " state='EXPIRED',scope_json=NULL,selections_json=NULL,listed_copies_json=NULL"
                + " WHERE state='PREVIEW'"
                + " AND expires_at<CURRENT_TIMESTAMP");
    }
}
