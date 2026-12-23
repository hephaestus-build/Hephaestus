package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

/** The instance's one product feedback destination setting. With no repository set, reports stay saved for the admins. */
@Entity
// A filed issue changes only the snapshot, without a lock. It must not write back the rest over an admin's save.
@DynamicUpdate
@Table(name = "product_feedback_destination")
@Getter
@Setter
@NoArgsConstructor
public class ProductFeedbackDestination {
    static final short SINGLETON = 1;

    @Id
    private short id = SINGLETON;

    /** {@code owner/name} of the public repository, or null for none. */
    @Column(name = "public_repository", length = 200)
    private @Nullable String publicRepository;

    /** {@code owner/name} of the private repository, or null for none. */
    @Setter(AccessLevel.NONE)
    @Column(name = "private_repository", length = 200)
    private @Nullable String privateRepository;

    /**
     * GitHub's ID of the private repository, which a rename keeps and a new repository of the same name does not have.
     * Null until GitHub answered for a row that an earlier release wrote.
     */
    @Setter(AccessLevel.NONE)
    @Column(name = "private_repository_native_id")
    private @Nullable Long privateRepositoryNativeId;

    /** The instance-level chat model that drafts issues, or null for none. */
    @Column(name = "llm_model_id")
    private @Nullable Long llmModelId;

    @Column(name = "daily_draft_limit", nullable = false)
    private int dailyDraftLimit = 50;

    /** New and unfiled reports stay saved for the admins while paused; follow-up, withdrawal and cleanup continue. */
    @Column(nullable = false)
    private boolean paused;

    /** The version of the privacy notice the sharing choice refers to; a new version asks every person again. */
    @Column(name = "notice_version", nullable = false)
    private int noticeVersion = 1;

    /** The public repository's open issues as {@code number<TAB>title} lines, newest update first. */
    @Column(name = "snapshot", columnDefinition = "text")
    private @Nullable String snapshot;

    @Column(name = "snapshot_at")
    private @Nullable Instant snapshotAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.EPOCH;

    @Column(name = "updated_by_account_id")
    private @Nullable Long updatedByAccountId;

    /** The name and the ID change together, so the ID never belongs to an earlier name. */
    void setPrivateRepository(@Nullable String nameWithOwner, @Nullable Long nativeId) {
        privateRepository = nameWithOwner;
        privateRepositoryNativeId = nativeId;
    }

    /**
     * The private repository as GitHub reports it now. Empty when none is set, when the app cannot reach it, and when
     * its name leads to another repository: no report may go there, and nothing found there proves anything.
     */
    Optional<ProductFeedbackIssues.Repository> reachPrivateRepository(ProductFeedbackIssues issues) {
        if (privateRepository == null) return Optional.empty();
        return issues.repository(privateRepository).filter(found -> !isAnotherRepository(found));
    }

    boolean isAnotherRepository(ProductFeedbackIssues.Repository found) {
        return privateRepositoryNativeId != null && privateRepositoryNativeId != found.id();
    }

    boolean configured() {
        return publicRepository != null || privateRepository != null;
    }
}
