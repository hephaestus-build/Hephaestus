package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PersonalFeedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalActions implements IntegrationActions.Authority {
    private final ObjectProvider<PersonalFeedback> feedback;

    @Override
    public String name() {
        return IntegrationActions.PERSONAL;
    }

    @Override
    public boolean answering(Source source) {
        return false;
    }

    @Override
    public boolean hold(Source source) {
        Long account = source.targetAccount();
        return account != null
                && feedback.getObject()
                        .hold(
                                source.owner().workspace(),
                                account,
                                UUID.fromString(source.decision()),
                                source.cause().at());
    }
}
