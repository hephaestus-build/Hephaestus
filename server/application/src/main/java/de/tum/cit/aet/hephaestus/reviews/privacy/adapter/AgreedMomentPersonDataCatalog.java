package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** The scheduled moments that name the person. The conversation export keeps the original store key. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("agreed_moment")
@ErasesColumns("agreed_moment.account_id")
class AgreedMomentPersonDataCatalog implements PersonDataCatalog.ConversationStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new PersonRows(
                jdbc,
                mapper,
                new PersonRows.Functions("person_plan_rows", "erase_person_plan_rows"),
                "agreed_moment",
                "workspace_id,id",
                "workspace_id,item_id,destination,due_at,selector"));
    }
}
