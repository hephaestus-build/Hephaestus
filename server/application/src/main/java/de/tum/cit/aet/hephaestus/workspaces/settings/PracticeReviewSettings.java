package de.tum.cit.aet.hephaestus.workspaces.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** PATCH null preserves an override; name the field in {@link #reset(java.util.Set)} to restore inheritance. */
@Embeddable
@Getter
@Setter
public class PracticeReviewSettings {

    /** Minimum minutes between reviews for the same PR/config; 0 disables the cooldown. */
    @Column(name = "practice_cooldown_minutes")
    @Nullable
    private Integer cooldownMinutes;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ALL'")
    @Column(name = "review_scope_repositories", nullable = false, length = 24)
    private ReviewScopeMode reviewScopeRepositories = ReviewScopeMode.ALL;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ALL'")
    @Column(name = "review_scope_people", nullable = false, length = 24)
    private ReviewScopeMode reviewScopePeople = ReviewScopeMode.ALL;

    @ColumnDefault("0")
    @Column(name = "practice_config_version", nullable = false)
    private long configVersion;

    public PracticeReviewPolicy snapshot() {
        return new PracticeReviewPolicy(cooldownMinutes, reviewScopeRepositories, reviewScopePeople, configVersion);
    }

    public static PracticeReviewSettings detached(PracticeReviewPolicy policy) {
        var settings = new PracticeReviewSettings();
        settings.replaceOverrides(policy);
        settings.configVersion = policy.configVersion();
        return settings;
    }

    public void replaceOverrides(PracticeReviewPolicy policy) {
        cooldownMinutes = policy.cooldownMinutes();
        reviewScopeRepositories = policy.reviewScopeRepositories();
        reviewScopePeople = policy.reviewScopePeople();
    }

    public int resolveCooldownMinutes(int fallback) {
        return cooldownMinutes != null ? cooldownMinutes : fallback;
    }

    /** PATCH semantics: only non-null fields overwrite; null leaves the current value untouched. */
    public void applyPatch(@Nullable Integer cooldownMinutes) {
        if (cooldownMinutes != null) this.cooldownMinutes = cooldownMinutes;
    }

    public void applyRollout(@Nullable ReviewScopeMode repositoryMode, @Nullable ReviewScopeMode personMode) {
        if (repositoryMode != null) this.reviewScopeRepositories = repositoryMode;
        if (personMode != null) this.reviewScopePeople = personMode;
    }

    public long incrementConfigVersion() {
        return ++configVersion;
    }

    /** Clear the named fields back to {@code null} (inherit the fleet default). */
    public void reset(@Nullable Set<PracticeReviewField> fields) {
        if (fields == null) {
            return;
        }
        for (PracticeReviewField field : fields) {
            // Switch EXPRESSION, not statement: the compiler then forces every constant to be
            // handled
            // here. The yielded value is unused; the exhaustiveness check is the point.
            boolean ignored = switch (field) {
                case COOLDOWN_MINUTES -> {
                    this.cooldownMinutes = null;
                    yield true;
                }
                case REVIEW_SCOPE -> {
                    this.reviewScopeRepositories = ReviewScopeMode.ALL;
                    this.reviewScopePeople = ReviewScopeMode.ALL;
                    yield true;
                }
            };
        }
    }
}
