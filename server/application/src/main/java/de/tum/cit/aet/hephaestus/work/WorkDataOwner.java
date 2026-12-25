package de.tum.cit.aet.hephaestus.work;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.adapter.ActivityPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.outline.adapter.IntegrationOutlinePersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.scm.privacy.ScmPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedWorkExportAdapter;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedWorkPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.submission.adapter.TeamSubmissionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobPersonDataCatalog;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class WorkDataOwner extends OwnedStores implements DataOwner {
    private final ObjectMapper mapper;
    private final CapturedWorkExportAdapter work;

    WorkDataOwner(
            ObjectMapper mapper,
            ActivityPersonDataCatalog activity,
            ItemEventPersonDataCatalog itemEvent,
            IntegrationOutlinePersonDataCatalog integrationOutline,
            ScmPersonDataCatalog scm,
            CapturedWorkPersonDataCatalog capturedWork,
            TeamSubmissionPersonDataCatalog teamSubmission,
            SyncJobPersonDataCatalog syncJob,
            CapturedWorkExportAdapter work) {
        super(activity, itemEvent, integrationOutline, scm, capturedWork, teamSubmission, syncJob);
        this.mapper = mapper;
        this.work = work;
    }

    @Override
    public Owner owner() {
        return Owner.WORK;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return records((Frozen) request);
        return List.of(
                new Section(PortableField.CAPTURED_WORK, mapper.valueToTree(work.versions(current.accountId()))));
    }
}
