package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeFileSizeDTO;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Collectors;

/** The bytes of a practice as files, and the refusal of one that has too many. */
final class PracticeFolderSize {
    private PracticeFolderSize() {}

    static long of(Map<String, String> folder) {
        return folder.values().stream().mapToLong(PracticeFolderSize::bytes).sum();
    }

    static long bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    static PracticeTooLargeException tooLarge(Map<String, String> folder, long total) {
        var largest = folder.entrySet().stream()
                .map(file -> new PracticeFileSizeDTO(file.getKey(), bytes(file.getValue())))
                .sorted(Comparator.comparingLong(PracticeFileSizeDTO::sizeBytes).reversed())
                .limit(3)
                .toList();
        var names = largest.stream()
                .map(file -> file.path() + " (" + kib(file.sizeBytes()) + " KiB)")
                .collect(Collectors.joining(", "));
        return new PracticeTooLargeException(
                "Keep the whole practice within " + PracticeFiles.MAX_BYTES / 1024 + " KiB. As files it has "
                        + kib(total) + " KiB. The largest are " + names + ".",
                total,
                largest);
    }

    /** Rounded up, so that a practice just over the limit does not read as one within it. */
    private static long kib(long bytes) {
        return Math.ceilDiv(bytes, 1024);
    }
}
