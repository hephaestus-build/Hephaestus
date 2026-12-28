package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record VersionContent(
        long practiceId,
        long versionId,
        int number,
        String slug,
        String name,
        String criteria,
        List<String> limits,
        @Nullable String about,
        Reads reads,
        @Nullable Condition appliesWhen,
        @Nullable Scan scan,
        String reviewDigest,
        long meaningKey,
        Unsupported unsupported) {
    public VersionContent {
        limits = List.copyOf(limits);
    }

    /** Returns the pin only when it belongs to the practice that names it. */
    public static @Nullable VersionContent pinned(
            Map<Long, VersionContent> versions, long practiceId, @Nullable Long versionId) {
        var pin = versionId == null ? null : versions.get(versionId);
        return pin != null && pin.practiceId() == practiceId ? pin : null;
    }

    public record Reads(String contract, List<Read> sources) {
        public Reads {
            sources = List.copyOf(sources);
        }
    }

    public record Read(String source, ReadNeed need) {}

    public record Condition(List<Clause> anyOf, String otherwise) {
        public Condition {
            anyOf = List.copyOf(anyOf);
        }
    }

    public record Clause(
            @Nullable List<String> changedPath,
            @Nullable List<String> diffContains,
            @Nullable String hasItems,
            boolean merged) {
        public Clause {
            changedPath = changedPath == null ? null : List.copyOf(changedPath);
            diffContains = diffContains == null ? null : List.copyOf(diffContains);
        }
    }

    public record Scan(String itemKind, List<String> include, List<String> exclude, List<String> context, Reads reads) {
        public Scan {
            include = List.copyOf(include);
            exclude = List.copyOf(exclude);
            context = List.copyOf(context);
        }
    }

    public record Unsupported(
            boolean notByHephaestus,
            boolean itemKind,
            List<String> events,
            @Nullable String about,
            @Nullable UnsupportedReads itemReads,
            @Nullable UnsupportedReads fileReads) {
        public Unsupported {
            events = List.copyOf(events);
        }
    }

    public record UnsupportedReads(String currentContract, List<Read> sources) {
        public UnsupportedReads {
            sources = List.copyOf(sources);
        }
    }
}
