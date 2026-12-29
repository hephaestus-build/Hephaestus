package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelSettingsAttribution;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class LlmSettingsAccountErasureAdapter implements ModelSettingsAttribution {
    private final InstanceLlmSettingsRepository repository;

    @Override
    public void eraseAccount(long accountId) {
        repository.clearPersonAttribution(accountId);
    }
}
