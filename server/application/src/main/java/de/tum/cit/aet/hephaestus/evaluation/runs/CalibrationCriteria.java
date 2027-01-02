package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class CalibrationCriteria {
    private final Criteria criteria;
    private final OwnerScope owners;

    @Transactional(readOnly = true)
    public void addTo(ObjectNode view, long ws, String version) {
        owners.ofWorkspaceJob(ws);
        var questions = criteria.of(ws, Long.parseLong(version)).orElse(null);
        if (questions == null) return;
        var list = view.putArray("criteria");
        for (var question : questions.all()) {
            var words = ((ObjectNode) question.words().deepCopy()).put("version", Long.toString(question.versionId()));
            words.set("basis", question.basis());
            list.add(words);
        }
    }
}
