package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.ai.spi.ModelSettingsAttribution;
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
