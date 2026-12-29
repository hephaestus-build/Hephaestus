package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction.Days;
import de.tum.cit.aet.hephaestus.operations.release.RunningRelease;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds and releases one research dataset synchronously: snapshot, assemble, authorise, return bytes.
 * Nothing is stored except the disclosure receipt and its protected subject mapping, and no
 * transaction is open while the caller sends the bytes.
 *
 * <p>This service does not authenticate. Its only callers are the instance-admin controllers, which
 * check the role, refuse delegated contexts and apply the deployment's assurance policy before calling in.
 * Fresh passkey verification is required by default.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Research datasets belong to the instance admin")
public class ResearchDisclosureService {

    static final int MAX_WINDOW_DAYS = 400;
    /** The bundled catalogue's location in the public source tree, resolvable at the exporting release. */
    static final String CATALOG_RESOURCE = "server/application/src/main/resources/practices";

    private final ResearchDatasetReader source;
    private final ResearchDisclosureRecorder recorder;
    private final RunningRelease release;
    private final ResearchProperties research;
    private final JsonMapper mapper;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public ResearchDisclosureService(
            ResearchDatasetReader source,
            ResearchDisclosureRecorder recorder,
            RunningRelease release,
            ResearchProperties research,
            JsonMapper mapper,
            Clock clock) {
        this.source = source;
        this.recorder = recorder;
        this.release = release;
        this.research = research;
        this.mapper = mapper;
        this.clock = clock;
    }

    public boolean hasOpen() {
        return recorder.hasOpen();
    }

    public static final class ReleasedDataset {
        private final UUID datasetId;
        private final byte[] content;

        public ReleasedDataset(UUID datasetId, byte[] content) {
            this.datasetId = datasetId;
            this.content = content;
        }

        public UUID datasetId() {
            return datasetId;
        }

        public byte[] content() {
            return content;
        }
    }

    /**
     * @param firstDay first UTC day of the window
     * @param lastDay last UTC day of the window, inclusive
     * @param useUntil end of permitted use, as the study protocol sets it; must lie in the future
     */
    public ReleasedDataset release(
            long workspaceId, LocalDate firstDay, LocalDate lastDay, Instant useUntil, long adminId) {
        Instant now = clock.instant();
        requireWindow(firstDay, lastDay);
        requireFutureUse(useUntil, now);
        Instant from = firstDay.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = lastDay.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        // Refuses taken days before the dataset is read. The recorder checks again under the release lock.
        recorder.requireUnusedDays(workspaceId, from, to);
        ResearchSnapshot snapshot = source.read(workspaceId, from, to);
        UUID datasetId = UUID.randomUUID();
        var assembled = ResearchDatasetAssembler.assemble(
                snapshot,
                datasetId,
                from,
                to,
                useUntil,
                research.minPeople(),
                standardSource(),
                ResearchPseudonyms.fresh(random));
        byte[] content = mapper.writeValueAsBytes(assembled.dataset());
        recorder.authorize(
                new ResearchDisclosureRecorder.Release(
                        datasetId, workspaceId, from, to, useUntil, sha256(content), assembled.receiptCounts()),
                snapshot,
                assembled.participantKeys(),
                adminId,
                clock.instant());
        return new ReleasedDataset(datasetId, content);
    }

    static void requireWindow(LocalDate firstDay, LocalDate lastDay) {
        if (lastDay.isBefore(firstDay) || firstDay.plusDays(MAX_WINDOW_DAYS).isBefore(lastDay.plusDays(1))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Choose a window of 1 to " + MAX_WINDOW_DAYS + " days.");
        }
    }

    /** Any future date the study protocol names. No maximum was selected, so none is imposed. */
    static void requireFutureUse(Instant useUntil, Instant now) {
        if (!useUntil.isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a use-until date in the future.");
        }
    }

    public List<ResearchDisclosureRecorder.OpenDisclosure> removalManifest() {
        return recorder.detectRemovals(clock.instant());
    }

    public int recordRemoved(UUID datasetId, List<String> participantKeys, long adminId) {
        if (participantKeys.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name at least one participant key.");
        }
        return recorder.recordRemoved(datasetId, participantKeys, adminId, clock.instant());
    }

    public void close(UUID datasetId, ResearchDisclosure.Closure closure, long adminId) {
        recorder.close(datasetId, closure, adminId, clock.instant());
    }

    public List<ResearchDisclosureRecorder.ReservedDays> reservedDays() {
        return recorder.reservedDays();
    }

    public void reserveDays(long workspaceId, Days days, long adminId) {
        requireReservable(days);
        recorder.reserveDays(workspaceId, days, adminId);
    }

    /** @param keep the parts that stay reserved; empty makes every one of these days available */
    public void narrowReservedDays(long workspaceId, Days reserved, List<Days> keep, long adminId) {
        requireReservable(reserved);
        for (Days part : keep) {
            requireReservable(part);
            boolean startsEarlier = reserved.firstDay() != null
                    && (part.firstDay() == null || part.firstDay().isBefore(reserved.firstDay()));
            if (startsEarlier || part.lastDay().isAfter(reserved.lastDay())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Keep only days that are reserved now. Reserve other days separately.");
            }
        }
        if (coversAll(reserved, keep)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "These are all the reserved days. Keep only a part of them.");
        }
        recorder.narrowReservedDays(workspaceId, reserved, keep, adminId);
    }

    /** @param parts lie inside {@code period} */
    private static boolean coversAll(Days period, List<Days> parts) {
        LocalDate uncovered = beginning(period);
        for (Days part : parts.stream()
                .sorted(Comparator.comparing(ResearchDisclosureService::beginning))
                .toList()) {
            if (beginning(part).isAfter(uncovered)) {
                return false;
            }
            LocalDate next = part.lastDay().plusDays(1);
            uncovered = next.isAfter(uncovered) ? next : uncovered;
        }
        return uncovered.isAfter(period.lastDay());
    }

    private static LocalDate beginning(Days days) {
        LocalDate first = days.firstDay();
        return first == null ? LocalDate.MIN : first;
    }

    /** Recovery reserves days up to the one after a release, so tomorrow is the latest day that can be reserved. */
    private void requireReservable(Days days) {
        LocalDate first = days.firstDay();
        if (days.lastDay()
                        .isAfter(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)
                                .plusDays(1))
                || days.lastDay().isBefore(LocalDate.EPOCH)
                || (first != null && (first.isBefore(LocalDate.EPOCH) || first.isAfter(days.lastDay())))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Choose days from 1970 through tomorrow, with the first day on or before the last day.");
        }
    }

    ResearchDataset.StandardSource standardSource() {
        var running = release.get();
        return new ResearchDataset.StandardSource(
                CATALOG_RESOURCE, running.version(), running.channel().name(), running.commit());
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
