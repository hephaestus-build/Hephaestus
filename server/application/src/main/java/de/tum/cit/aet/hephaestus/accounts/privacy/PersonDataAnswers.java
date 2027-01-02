package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataAdminController.ExternalDeliveryDTO;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataAdminController.PersonDataRequestDTO;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataAdminController.PersonDataScopeDTO;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataAdminController.PersonDataStoreDTO;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataAdminController.PersonDataStoreState;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataAdminController.ResolvedIdentityDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest.State;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** What an administrator sees of a person-data request: names, states and the number of records, never the records. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonDataAnswers {
    private final PersonDataNames names;
    private final ObjectMapper mapper;

    PersonDataRequestDTO of(PersonDataService.Snapshot snapshot) {
        var r = snapshot.request();
        var done = PersonDataStoreReceipt.read(mapper, r.getCompletedJson()).keySet();
        var open = r.getState() == State.FAILED ? PersonDataStoreState.NOT_CONFIRMED : PersonDataStoreState.NOT_DONE;
        var counts = mapper.readValue(r.getCountsJson(), new TypeReference<Map<String, Long>>() {});
        boolean dataFound = counts.entrySet().stream()
                .anyMatch(
                        store -> store.getValue() > 0 && !store.getKey().equals(CorePrivacyPersonDataCatalog.REQUEST));
        var stores = counts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(store -> new PersonDataStoreDTO(
                        store.getKey(),
                        store.getValue(),
                        done.contains(store.getKey()) ? PersonDataStoreState.DONE : open))
                .toList();
        var locations = snapshot.copies().stream()
                .map(copy -> new ExternalDeliveryDTO(
                        copy.workspaceId(),
                        copy.locator(),
                        copy.handler(),
                        snapshot.late().contains(new ExternalDelivery(copy.workspaceId(), copy.locator()))))
                .toList();
        return new PersonDataRequestDTO(
                r.getId(),
                r.getState(),
                r.getExpiresAt(),
                dataFound,
                stores,
                locations,
                r.getFailureCode(),
                r.getState() == State.ERASING ? r.getWaitingFor() : null,
                scope(r.getScopeJson()),
                r.getDeliveredAt());
    }

    private @Nullable PersonDataScopeDTO scope(@Nullable String json) {
        if (json == null) return null;
        var scope = mapper.readValue(json, PersonScope.class);
        return new PersonDataScopeDTO(
                scope.accountId(),
                scope.accountId() == null ? null : names.accountName(scope.accountId()),
                scope.identities().stream()
                        .map(identity -> new ResolvedIdentityDTO(
                                identity.serverId(),
                                identity.subject(),
                                identity.providerTeamId(),
                                names.login(identity)))
                        .toList());
    }
}
