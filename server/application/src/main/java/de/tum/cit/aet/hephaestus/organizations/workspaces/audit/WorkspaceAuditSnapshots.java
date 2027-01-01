package de.tum.cit.aet.hephaestus.organizations.workspaces.audit;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceFeatures;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;

/**
 * Audit snapshots for workspace-administration changes. Records carry no secrets.
 */
public final class WorkspaceAuditSnapshots {

    private WorkspaceAuditSnapshots() {}

    public record FeaturesSnapshot(
            @Nullable Boolean practicesEnabled,
            @Nullable Boolean practiceReviewEventEnabled,
            @Nullable Boolean practiceReviewRequestEnabled,
            @Nullable Boolean boardReviewsEnabled)
            implements ConfigAuditSnapshot {
        public static FeaturesSnapshot of(WorkspaceFeatures f) {
            return new FeaturesSnapshot(
                    f.getPracticesEnabled(),
                    f.getPracticeReviewEventEnabled(),
                    f.getPracticeReviewRequestEnabled(),
                    f.getBoardReviewsEnabled());
        }
    }

    public record PasskeyPolicySnapshot(boolean required) implements ConfigAuditSnapshot {}

    /** Whether the workspace has its own support resources, and the SHA-256 of the text: never the text itself. */
    public record SupportResourcesSnapshot(
            boolean set, @Nullable String digest) implements ConfigAuditSnapshot {
        public static SupportResourcesSnapshot of(@Nullable String text) {
            if (text == null) {
                return new SupportResourcesSnapshot(false, null);
            }
            try {
                return new SupportResourcesSnapshot(
                        true,
                        HexFormat.of()
                                .formatHex(MessageDigest.getInstance("SHA-256")
                                        .digest(text.getBytes(StandardCharsets.UTF_8))));
            } catch (NoSuchAlgorithmException missing) {
                throw new IllegalStateException("Every Java platform provides SHA-256", missing);
            }
        }
    }

    /** {@code roleSource} is null in rows written before the source was recorded. */
    public record RoleSnapshot(
            @Nullable String role, boolean hidden, @Nullable String roleSource) implements ConfigAuditSnapshot {}

    /** Whether people from the connection can join. */
    public record MemberConnectionSnapshot(boolean enabled) implements ConfigAuditSnapshot {}

    /** The date on which a closed workspace is erased, or null while none is set. */
    public record ErasureSnapshot(@Nullable Instant eraseAfter) implements ConfigAuditSnapshot {}

    /** When an owner asked for the deletion of the workspace, and the status, because the request suspends it. */
    public record DeletionSnapshot(String status, @Nullable Instant deletionRequestedAt)
            implements ConfigAuditSnapshot {
        public static DeletionSnapshot of(Workspace w) {
            return new DeletionSnapshot(w.getStatus().name(), w.getDeletionRequestedAt());
        }
    }

    /** @param unsettledComments how many unsettled comments the purge deleted; null for any other change, and for none */
    public record StatusSnapshot(
            @Nullable String status, @Nullable Integer unsettledComments) implements ConfigAuditSnapshot {
        public StatusSnapshot(@Nullable String status) {
            this(status, null);
        }

        public static StatusSnapshot of(Workspace w) {
            return new StatusSnapshot(
                    w.getStatus() == null ? null : w.getStatus().name());
        }
    }
}
