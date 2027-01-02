package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TellableFindings;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FindingTexts implements TellableFindings {
    private final FindingWords words;
    private final StoppedFindings stopped;

    @Override
    public Map<UUID, String> texts(long workspaceId, Collection<UUID> versionIds) {
        var texts = new HashMap<UUID, String>();
        words.of(workspaceId, versionIds)
                .forEach((version, said) -> texts.put(
                        version,
                        said.explanation() == null ? said.statement() : said.statement() + "\n" + said.explanation()));
        texts.keySet().removeAll(stopped.among(workspaceId, versionIds));
        return texts;
    }
}
