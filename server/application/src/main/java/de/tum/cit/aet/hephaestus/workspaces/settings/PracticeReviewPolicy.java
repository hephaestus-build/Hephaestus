package de.tum.cit.aet.hephaestus.workspaces.settings;

import java.util.Set;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** A detached policy value uses the same reset and patch rules as its stored settings. */
public record PracticeReviewPolicy(
        @Nullable Integer cooldownMinutes,
        ReviewScopeMode reviewScopeRepositories,
        ReviewScopeMode reviewScopePeople,
        long configVersion) {
    public int resolveCooldownMinutes(int fallback) {
        return PracticeReviewSettings.detached(this).resolveCooldownMinutes(fallback);
    }

    public PracticeReviewPolicy reset(@Nullable Set<PracticeReviewField> fields) {
        return edit(settings -> settings.reset(fields));
    }

    public PracticeReviewPolicy applyPatch(@Nullable Integer cooldown) {
        return edit(settings -> settings.applyPatch(cooldown));
    }

    public PracticeReviewPolicy applyRollout(@Nullable ReviewScopeMode repositories, @Nullable ReviewScopeMode people) {
        return edit(settings -> settings.applyRollout(repositories, people));
    }

    private PracticeReviewPolicy edit(Consumer<PracticeReviewSettings> change) {
        var detached = PracticeReviewSettings.detached(this);
        change.accept(detached);
        return detached.snapshot();
    }
}
