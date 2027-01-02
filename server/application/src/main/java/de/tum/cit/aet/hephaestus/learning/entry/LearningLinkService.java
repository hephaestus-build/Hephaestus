package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Says what helps with what. Each change names what the admin saw, and it is one write. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LearningLinkService {
    private final LearningLinkRepository links;
    private final LearningChanges changes;

    /** Says what helps with an entry, in the order in which people read it. */
    @Transactional
    public void setHelpedBy(WorkspaceContext ctx, String key, List<String> from, List<String> to) {
        changes.change(ctx, key, entry -> {
            var now = links.helpedBy(ctx.id(), entry.id());
            if (now.equals(to)) return;
            LearningChanges.requireSame(now, from);
            if (new HashSet<>(to).size() != to.size()) throw new InvalidInputException("Name each entry once.");
            var types = types(ctx, to);
            types.forEach((other, type) -> requireHelp(other, type, key, entry.type()));
            links.setHelpedBy(ctx.id(), entry, to);
        });
    }

    /** Says what an entry helps with. It comes last in each new place. */
    @Transactional
    public void setHelpsWith(WorkspaceContext ctx, String key, List<String> from, List<String> to) {
        changes.change(ctx, key, entry -> {
            var now = new HashSet<>(links.helpsWith(ctx.id(), entry.id()));
            var wanted = new HashSet<>(to);
            if (now.equals(wanted)) return;
            LearningChanges.requireSame(now, new HashSet<>(from));
            var gone = new HashSet<>(now);
            gone.removeAll(wanted);
            links.remove(ctx.id(), entry, gone);
            wanted.removeAll(now);
            add(ctx, entry, wanted);
        });
    }

    /** The caller holds the lock of the workspace. */
    void add(WorkspaceContext ctx, Entry entry, Set<String> targets) {
        var types = types(ctx, targets);
        types.forEach((target, type) -> requireHelp(entry.key(), entry.type(), target, type));
        links.add(ctx.id(), entry, targets);
    }

    private Map<String, LearningType> types(WorkspaceContext ctx, Collection<String> keys) {
        var types = links.types(ctx.id(), keys);
        for (var key : keys)
            if (!types.containsKey(key))
                throw new InvalidInputException("There is no entry with the key " + key + ". Load the list again.");
        return types;
    }

    private static void requireHelp(String helper, LearningType from, String target, LearningType to) {
        if (!from.canHelpWith(to)) throw refused(helper, target);
    }

    /** The types of the two entries do not allow the link. */
    public static InvalidInputException refused(String helper, String target) {
        return new InvalidInputException(
                "“" + helper + "” cannot help with “" + target + "”. Learning outcomes help with"
                        + " competencies, activities with both, practices with all three, and guides, examples and cases with"
                        + " practices too.");
    }
}
