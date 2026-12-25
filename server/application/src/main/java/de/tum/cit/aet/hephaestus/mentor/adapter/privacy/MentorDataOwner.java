package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCheckInPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorContactSettingsPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPlacePersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationToolResultCopyPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TeamMessagePersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.slack.adapter.IntegrationSlackPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class MentorDataOwner extends OwnedStores implements DataOwner {
    private final MentorExport mentor;

    MentorDataOwner(
            ObjectMapper mapper,
            MentorCheckInPersonDataCatalog mentorCheckIn,
            MentorContactSettingsPersonDataCatalog mentorContactSettings,
            MentorPersonDataCatalog mentorCatalog,
            MentorPlacePersonDataCatalog mentorPlace,
            MentoringPlanPersonDataCatalog mentoringPlan,
            TeamAdvicePersonDataCatalog teamAdvice,
            ConversationPersonDataCatalog conversation,
            ConversationToolResultCopyPersonDataCatalog conversationToolResultCopy,
            TeamMessagePersonDataCatalog teamMessage,
            IntegrationSlackPersonDataCatalog integrationSlack,
            MentorExport mentor) {
        super(
                mapper,
                mentorCheckIn,
                mentorContactSettings,
                mentorCatalog,
                mentorPlace,
                mentoringPlan,
                teamAdvice,
                conversation,
                conversationToolResultCopy,
                teamMessage,
                integrationSlack);
        this.mentor = mentor;
    }

    @Override
    public Owner owner() {
        return Owner.MENTOR;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return records((Frozen) request);
        return mentor.sections(current.accountId());
    }
}
