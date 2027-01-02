package de.tum.cit.aet.hephaestus.learning.outcomes;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningChanges;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Entry;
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

/** Gives the competencies of a workspace their order and their look. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CompetencyService {
    private final CompetencyRepository competencies;
    private final LearningChanges changes;

    @Transactional
    public void setOrder(WorkspaceContext ctx, List<String> from, List<String> to) {
        changes.lock(ctx);
        var now = competencies.order(ctx.id());
        if (now.equals(to)) return;
        LearningChanges.requireSame(now, from);
        if (to.size() != now.size() || !new HashSet<>(to).equals(new HashSet<>(now)))
            throw new InvalidInputException("Name every competency once in the new order.");
        competencies.setOrder(ctx.id(), to);
    }

    @Transactional
    public void setLook(WorkspaceContext ctx, String key, @Nullable String icon, @Nullable String color) {
        changes.change(ctx, key, entry -> {
            requireCompetency(entry);
            competencies.setLook(ctx.id(), entry.id(), icon, color);
        });
    }

    private static void requireCompetency(Entry entry) {
        if (entry.type() != LearningType.COMPETENCY) throw new EntityNotFoundException("Competency", entry.key());
    }
}
