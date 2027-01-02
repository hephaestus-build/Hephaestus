package de.tum.cit.aet.hephaestus.context.entities.actors.scm;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonValue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.BaseGitServiceEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Locale;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A person, bot, or organization as a provider names it, such as the author of an issue, a pull request or a comment.
 * The row copies the profile of the provider. GitHub and GitLab write these rows. Slack and Outline keep the key of a
 * writer in tables of their own; a row here can hold such a key too. The server, {@link #providerUserKey} and
 * {@link #providerTeamId} name the person, as in {@code PersonIdentity}. {@code nativeId} is the key as a number. The
 * database derives it, and it is empty for a key that is no number or that belongs to a team.
 */
@Entity
@AttributeOverride(name = "nativeId", column = @Column(name = "native_number", insertable = false, updatable = false))
// An update names only the columns it changes. The erasure trigger runs BEFORE UPDATE, and an UPDATE that names a key
// column then locks the row FOR UPDATE, which blocks every foreign-key write that references the person until commit.
@DynamicUpdate
// Unique constraint on LOWER(login) is managed by Liquibase (functional index — not expressible in JPA).
@Table(
        name = "provider_user",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_provider_user_server",
                    columnNames = {"id", "server_id"}),
            @UniqueConstraint(
                    name = "uq_provider_user_person",
                    columnNames = {"server_id", "provider_user_key", "provider_team_id"}),
        })
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class ProviderUser extends BaseGitServiceEntity {

    @Column(nullable = false)
    private String providerUserKey;

    /** The team that the key belongs to, or an empty text when the provider has one list of accounts. */
    @Column(nullable = false)
    private String providerTeamId = "";

    /** Names an account of a provider that numbers its accounts. */
    @Override
    public void setNativeId(Long nativeId) {
        super.setNativeId(nativeId);
        providerUserKey = nativeId.toString();
    }

    @NonNull
    private String login;

    @NonNull
    private String avatarUrl;

    @Nullable
    // Display name from Git provider; null until populated by API sync.
    // DTOs fall back to login for display when this is null.
    private String name;

    private String email;

    @NonNull
    private String htmlUrl;

    @NonNull
    @Enumerated(EnumType.STRING)
    private Type type;

    @JsonFormat(with = JsonFormat.Feature.ACCEPT_CASE_INSENSITIVE_VALUES)
    public enum Type {
        USER,
        ORGANIZATION,
        BOT;

        @JsonCreator
        public static @Nullable Type fromString(@Nullable String value) {
            if (value == null) {
                return null;
            }
            return Type.valueOf(value.toUpperCase(Locale.ROOT));
        }

        @JsonValue
        public String toValue() {
            return name();
        }
    }
}
