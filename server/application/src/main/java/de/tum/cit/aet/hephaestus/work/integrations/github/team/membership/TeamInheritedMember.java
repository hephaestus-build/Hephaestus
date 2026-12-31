package de.tum.cit.aet.hephaestus.work.integrations.github.team.membership;

import de.tum.cit.aet.hephaestus.work.integrations.github.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.jspecify.annotations.Nullable;

/** Display evidence only. A subgroup's inherited access never contributes to workspace grants. */
@Entity
@Table(
        name = "team_inherited_member",
        indexes = @Index(name = "idx_team_inherited_member_user", columnList = "user_id"))
@IdClass(TeamInheritedMember.Key.class)
@NoArgsConstructor
@Getter
public class TeamInheritedMember {
    public record Key(Long team, Long user) {}

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "team_id", foreignKey = @ForeignKey(name = "fk_team_inherited_member_team"))
    private Team team;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "user_id", foreignKey = @ForeignKey(name = "fk_team_inherited_member_user"))
    private User user;

    @Column(nullable = false)
    private String nativeRole;

    /** The provider's id of the GitLab group that grants the membership; null where no single group was named. */
    private @Nullable Long grantedByGroupId;

    private @Nullable Instant expiresAt;
}
