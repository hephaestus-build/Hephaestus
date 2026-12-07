package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.workspace.exception.InvalidWorkspaceSlugException;
import de.tum.cit.aet.hephaestus.workspace.exception.WorkspaceSlugConflictException;
import de.tum.cit.aet.hephaestus.workspace.validation.WorkspaceSlugValidator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Allocates available workspace names and records permanent rename history. */
@Service
public class WorkspaceSlugService {

    private static final int SLUG_MIN_LENGTH = WorkspaceSlugValidator.MIN_LENGTH;
    private static final int SLUG_MAX_LENGTH = WorkspaceSlugValidator.MAX_LENGTH;

    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceSlugHistoryRepository workspaceSlugHistoryRepository;
    private final WorkspaceSlugReservationRepository reservations;
    private final WorkspaceNamespaceReservation erasedNamespaces;

    public WorkspaceSlugService(
            WorkspaceRepository workspaceRepository,
            WorkspaceSlugHistoryRepository workspaceSlugHistoryRepository,
            WorkspaceSlugReservationRepository reservations,
            WorkspaceNamespaceReservation erasedNamespaces) {
        this.workspaceRepository = workspaceRepository;
        this.workspaceSlugHistoryRepository = workspaceSlugHistoryRepository;
        this.reservations = reservations;
        this.erasedNamespaces = erasedNamespaces;
    }

    /**
     * Normalize a slug to lowercase hyphen-delimited format.
     *
     * @param slug the raw slug input
     * @return normalized slug or null if input is null
     */
    public @Nullable String normalize(@Nullable String slug) {
        if (slug == null) {
            return null;
        }
        String normalized = slug.trim().toLowerCase(Locale.ROOT);
        normalized = normalized
                .replace('_', '-')
                .replaceAll("\\s+", "-")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-|-$", "");
        return normalized;
    }

    /**
     * Validate a slug against naming rules.
     *
     * @param slug the slug to validate
     * @throws InvalidWorkspaceSlugException if the slug is invalid
     */
    public void validate(String slug) {
        if (slug == null) {
            throw new InvalidWorkspaceSlugException("null");
        }
        if (!WorkspaceSlugValidator.isAssignable(slug)) {
            throw new InvalidWorkspaceSlugException(slug);
        }
    }

    /**
     * Check if a slug is available (valid, not in use, and never previously used, also by an erased namespace).
     *
     * @param slug the slug to check
     * @return true if the slug is available
     */
    public boolean isAvailable(String slug) {
        return WorkspaceSlugValidator.isAssignable(slug)
                && !workspaceRepository.existsByWorkspaceSlug(slug)
                && !isReserved(slug)
                && !workspaceSlugHistoryRepository.existsByOldSlug(slug);
    }

    /** Whether a workspace uses this slug now, as opposed to an earlier slug that only a reservation keeps. */
    public boolean isCurrentSlug(String slug) {
        return workspaceRepository.existsByWorkspaceSlug(slug);
    }

    /**
     * Whether a slug of either kind is reserved: as itself, or as the keyed token that an erased namespace or an ended
     * personal space keeps instead. The database cannot check the token, whose key it never holds, so every creator
     * of a slug asks this.
     */
    public boolean isReserved(String slug) {
        return reservations.existsById(slug) || reservations.existsById(erasedNamespaces.slugToken(slug));
    }

    /**
     * Keeps an ended personal space's address reserved only as its keyed token, in the caller's transaction: the
     * plaintext goes, and {@link #isReserved} still answers true.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void retire(String slug) {
        reservations.release(slug);
        reservations.reserve(erasedNamespaces.slugToken(slug));
    }

    /** Reserves a slug only as its keyed token, in the caller's transaction, so {@link #isReserved} answers true. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveAsToken(String slug) {
        reservations.reserve(erasedNamespaces.slugToken(slug));
    }

    /** The slug that a name normalizes to, before a suffix that avoids a collision. */
    public String label(String name) {
        String normalized = Objects.requireNonNull(normalize(name)).replaceAll("[^a-z0-9-]", "-");
        normalized = Objects.requireNonNull(normalize(normalized));
        return normalized.isEmpty() ? "workspace" : normalized;
    }

    /**
     * Allocate an available slug, adding suffixes if needed to avoid collisions.
     *
     * @param desiredSlug the preferred slug
     * @param suffixSeed additional entropy for suffix generation (e.g., installation ID)
     * @return an available slug
     * @throws WorkspaceSlugConflictException if no available slug could be found
     */
    public String allocate(String desiredSlug, String suffixSeed) {
        String normalized = label(desiredSlug);
        if (isAvailable(normalized)) {
            return normalized;
        }

        String seedInput = (suffixSeed == null ? "" : suffixSeed) + "-" + desiredSlug;
        String hash = shortHash(seedInput, 10);
        String suffix = "-" + hash;

        String candidate = buildCandidate(normalized, suffix);
        if (candidate != null) {
            return candidate;
        }

        for (int attempt = 1; attempt <= 50; attempt++) {
            candidate = buildCandidate(normalized, suffix + "-" + attempt);
            if (candidate != null) {
                return candidate;
            }
        }

        throw new WorkspaceSlugConflictException(desiredSlug);
    }

    /**
     * Record a slug rename in history for redirect support.
     *
     * @param workspace the workspace being renamed
     * @param oldSlug the previous slug
     * @param newSlug the new slug
     */
    @Transactional
    public void recordRename(Workspace workspace, String oldSlug, String newSlug) {
        WorkspaceSlugHistory historyEntry = new WorkspaceSlugHistory();
        historyEntry.setWorkspace(workspace);
        historyEntry.setOldSlug(oldSlug);
        historyEntry.setNewSlug(newSlug);
        historyEntry.setChangedAt(Instant.now());
        workspaceSlugHistoryRepository.save(historyEntry);
    }

    private @Nullable String buildCandidate(String baseSlug, String suffix) {
        int maxBaseLen = Math.max(SLUG_MIN_LENGTH, SLUG_MAX_LENGTH - suffix.length());
        String base = baseSlug.length() > maxBaseLen ? baseSlug.substring(0, maxBaseLen) : baseSlug;
        String candidate = Objects.requireNonNull(normalize(base + suffix));
        if (candidate.length() < SLUG_MIN_LENGTH) {
            return null;
        }
        return isAvailable(candidate) ? candidate : null;
    }

    private String shortHash(String input, int length) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            String hex = HexFormat.of().formatHex(hashBytes);
            return hex.substring(0, Math.min(length, hex.length()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
