package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's growth points (ADR 0130), in every workspace and in every state. An erasure deletes them, tombstones
 * included. The export lists what the learning bundle carries, without the digest of the work or the reviewed item.
 *
 * <p>The store is live: a point written between the preview and the request goes too. No other store rests on a growth
 * point, and a point rests on no other store's row.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("growth_point")
public class GrowthPointPersonDataCatalog implements PersonDataCatalog {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "growth_point",
                "growth_point",
                "t.account_id=:account",
                "id,workspace_id,portable_id,revision,made_by,identity_key,comparability_class,outcome,occurred_week,"
                        + "state,origin_instance_id,origin_portable_id",
                "id,workspace_id",
                "",
                -133));
    }
}
