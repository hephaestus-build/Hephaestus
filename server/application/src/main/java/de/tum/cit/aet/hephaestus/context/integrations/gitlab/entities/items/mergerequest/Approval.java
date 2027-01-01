package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/** The approval of one person on a merge request: one row for each person, also after the person took it back. */
@Entity
@Table(
        schema = "gitlab",
        name = "approval",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_approval",
                        columnNames = {"merge_request_id", "user_id"}))
@Getter
@Setter
@NoArgsConstructor
public class Approval {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "merge_request_id", foreignKey = @ForeignKey(name = "fk_approval_merge_request"))
    private MergeRequest mergeRequest;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", foreignKey = @ForeignKey(name = "fk_approval_user"))
    private ProviderUser user;

    private @Nullable Instant approvedAt;

    private @Nullable Instant withdrawnAt;
}
