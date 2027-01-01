package de.tum.cit.aet.hephaestus.learning.competencies;

import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryService;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Orders the competencies of a workspace and says what explains them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CompetencyService {
    private final CompetencyRepository competencies;
    private final LearningEntryService entries;

    @Transactional
    public void setOrder(WorkspaceContext ctx, List<String> from, List<String> to) {
        entries.lock(ctx);
        var now = competencies.order(ctx.id());
        if (now.equals(to)) return;
        LearningEntryService.requireSame(now, from);
        if (to.size() != now.size() || !new HashSet<>(to).equals(new HashSet<>(now)))
            throw new InvalidInputException("Name every competency once in the new order.");
        competencies.setOrder(ctx.id(), to);
    }

    @Transactional
    public void setMaterial(WorkspaceContext ctx, String key, List<String> from, List<String> to) {
        entries.change(ctx, key, entry -> {
            requireCompetency(entry);
            var now = competencies.material(ctx.id(), entry.id());
            if (now.equals(to)) return;
            LearningEntryService.requireSame(now, from);
            if (new HashSet<>(to).size() != to.size()) throw new InvalidInputException("Name each material once.");
            if (competencies.setMaterial(ctx.id(), entry.id(), to) != to.size())
                throw new InvalidInputException("Some of this material does not exist. Load the list again.");
        });
    }

    @Transactional
    public void setLook(WorkspaceContext ctx, String key, @Nullable String icon, @Nullable String color) {
        entries.change(ctx, key, entry -> {
            requireCompetency(entry);
            competencies.setLook(ctx.id(), entry.id(), icon, color);
        });
    }

    private static void requireCompetency(Entry entry) {
        if (entry.kind() != LearningKind.COMPETENCY) throw new EntityNotFoundException("Competency", entry.key());
    }
}
