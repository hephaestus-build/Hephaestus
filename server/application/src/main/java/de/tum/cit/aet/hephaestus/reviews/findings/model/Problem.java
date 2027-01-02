package de.tum.cit.aet.hephaestus.reviews.findings.model;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * One problem of one item, over all its revisions. Each check that looked for it adds a {@link Finding}. The row holds
 * no words, no severity and no state: those belong to a finding, or are computed from the findings.
 */
@Entity
@Immutable
@RawCheckAccess
@Table(
        name = "problem",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_problem_workspace",
                    columnNames = {"id", "workspace_id"}),
            // The migration declares it NULLS NOT DISTINCT, so the work has one problem of a key too.
            @UniqueConstraint(
                    name = "uk_problem_subject",
                    columnNames = {"workspace_id", "item_id", "practice_id", "about_account_id", "about_role", "key"})
        },
        indexes = @Index(name = "idx_problem_practice", columnList = "workspace_id,practice_id"))
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@NamedInterface(name = "model", propagate = false)
public class Problem {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private long itemId;

    @Column(name = "practice_id", nullable = false, updatable = false)
    private long practiceId;

    @Column(name = "about_account_id", updatable = false)
    private @Nullable Long aboutAccountId;

    @Column(name = "about_role", length = 32, updatable = false)
    private @Nullable String aboutRole;

    /**
     * What makes this the same problem at the next revision: the key that the workflow gave it, or the digest of its
     * first quote. It is unique among the problems of one item, practice and subject.
     */
    @Column(name = "key", nullable = false, columnDefinition = "TEXT", updatable = false)
    private String key;

    public About about() {
        return new About(aboutAccountId, aboutRole);
    }
}
