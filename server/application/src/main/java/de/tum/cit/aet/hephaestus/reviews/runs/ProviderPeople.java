package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The row of each person whom work names. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ProviderPeople {
    private final JdbcClient jdbc;

    /** A person without a row gets one. Another writer can store the same person first, and this one then waits. */
    public long idOf(PersonIdentity person) {
        return jdbc.sql("""
                INSERT INTO public.provider_user(server_id,provider_user_key,provider_team_id) VALUES (:server,:key,:team)
                ON CONFLICT (server_id,provider_user_key,provider_team_id) DO UPDATE SET server_id=excluded.server_id
                RETURNING id
                """)
                .param("server", person.serverId())
                .param("key", person.subject())
                .param("team", person.providerTeamId())
                .query(Long.class)
                .single();
    }
}
