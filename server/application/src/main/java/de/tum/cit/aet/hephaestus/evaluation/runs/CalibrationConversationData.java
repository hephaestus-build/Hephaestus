package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.evaluation.cases.CalibrationCleanup;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@RequiredArgsConstructor
@PersonDataStores("workflow_conversation")
@ErasesColumns("workflow_conversation.account_id")
class CalibrationConversationData implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ObjectMapper mapper;
    private final ObjectProvider<CalibrationCleanup> calibration;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new LiveJdbcPersonDataStore(
                        namedJdbc,
                        mapper,
                        "workflow_conversation",
                        "workflow_conversation",
                        "t.account_id=:account",
                        "id,workspace_id,workflow_key,case_id,source_run,created_at,stopped",
                        "id,workspace_id",
                        "") {
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope person) {
                        var rows = super.export(selection, person);
                        var account = person.accountId();
                        if (account != null)
                            calibration.ifAvailable(service -> {
                                for (var row : rows) {
                                    if (row instanceof ObjectNode data)
                                        data.set(
                                                "inputs",
                                                service.inputs(
                                                        data.required("workspace_id")
                                                                .asLong(),
                                                        account,
                                                        UUID.fromString(data.required("id")
                                                                .asString())));
                                }
                            });
                        return rows;
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope person) {
                        var account = person.accountId();
                        if (account != null) calibration.ifAvailable(c -> c.account(account));
                        return super.erase(selection, person);
                    }
                });
    }
}
