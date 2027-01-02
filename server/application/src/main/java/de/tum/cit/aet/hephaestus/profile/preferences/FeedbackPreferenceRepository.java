package de.tum.cit.aet.hephaestus.profile.preferences;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("The owner row policy scopes the preferences to their account")
@Transactional(readOnly = true)
public interface FeedbackPreferenceRepository extends JpaRepository<FeedbackPreference, UUID> {
    List<FeedbackPreference> findByAccountIdOrderById(long accountId);

    @NativeQuery("""
            SELECT f.account_id AS "accountId", f.on_kind AS "onKind", f.on_id AS "onId", f.words
            FROM public.feedback_preferences_on_item(:workspaceId, :itemId) f
            """)
    List<OnItem> onItem(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** One preference for an item, with the target that the person named. */
    interface OnItem {
        long getAccountId();

        @Nullable
        String getOnKind();

        @Nullable
        String getOnId();

        String getWords();
    }

    /** One change of a person's profile at a time. The key covers the preferences and the note. */
    @NativeQuery("SELECT count(pg_advisory_xact_lock(hashtextextended('profile:' || CAST(:accountId AS text), 0)))")
    long lockOwner(@Param("accountId") long accountId);
}
