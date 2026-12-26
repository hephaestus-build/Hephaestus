package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads the settings row of the instance. */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Singleton instance-wide settings row — no tenant dimension exists")
public class InstanceSettingsService implements OperatorStatementQuery {
    private final InstanceSettingsRepository repository;

    @Transactional(readOnly = true)
    public InstanceSettings get() {
        return current();
    }

    private InstanceSettings current() {
        return repository.findById(InstanceSettings.SINGLETON_ID).orElseGet(InstanceSettings::unset);
    }

    @Override
    @Transactional(readOnly = true)
    public OperatorStatementDTO operatorStatement() {
        InstanceSettings settings = current();
        return new OperatorStatementDTO(
                settings.getOperatorName(),
                settings.getOperatorStatementUrl(),
                settings.isOperatorNotEmployer(),
                settings.getSupportResources());
    }
}
