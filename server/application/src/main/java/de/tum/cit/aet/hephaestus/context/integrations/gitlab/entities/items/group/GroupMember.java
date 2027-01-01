package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/** A person of a group, once for each way that gives the access. */
@Entity
@Table(schema = "gitlab", name = "group_member")
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class GroupMember {

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Id id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("groupId")
    @JoinColumn(name = "group_id", foreignKey = @ForeignKey(name = "fk_group_member_group"))
    private Group group;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    @JoinColumn(name = "user_id", foreignKey = @ForeignKey(name = "fk_group_member_user"))
    private ProviderUser user;

    /** GitLab's own word for the role. */
    @Column(length = 32)
    private @Nullable String accessLevel;

    /** GitLab's id of the group that gives the access, for an origin other than DIRECT. */
    private @Nullable Long fromGroupNativeId;

    private @Nullable Instant expiresAt;

    public GroupMember(Group group, ProviderUser user, MemberOrigin origin) {
        this.group = group;
        this.user = user;
        this.id = new Id(group.getId(), user.getId(), origin);
    }

    @Embeddable
    public record Id(
            @Column(name = "group_id") Long groupId,
            @Column(name = "user_id") Long userId,

            @Enumerated(EnumType.STRING) @Column(length = 16)
            MemberOrigin origin)
            implements Serializable {}
}
