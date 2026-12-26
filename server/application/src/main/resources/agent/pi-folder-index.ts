import {
	CANDIDATE_LIMITS,
	type CitationCapabilities,
} from "./work/practice-scripts/lib/core/contract.ts";
import { z } from "./work/practice-scripts/lib/core/practice-script.ts";

const relativePath = z
	.string()
	.min(1)
	.refine(
		(path) =>
			!path.startsWith("/") &&
			!path.includes("\\") &&
			path.split("/").every((segment) => segment !== "." && segment !== ".." && segment !== ""),
	);
const citableTextSchema = z.strictObject({
	source: z.string().min(1),
	path: z.string().min(1).max(CANDIDATE_LIMITS.pathChars),
	side: z.enum(["OLD", "NEW"]),
	commit: z
		.string()
		.min(1)
		.max(CANDIDATE_LIMITS.versionChars)
		.nullish()
		.transform((value) => value ?? null),
	stagedPath: relativePath,
	sha256: z.string().regex(/^[0-9a-f]{64}$/u),
});
export type CitableText = z.infer<typeof citableTextSchema>;

/** The manifest owns each logical text's immutable staged bytes. */
export function citableTextIndex(value: unknown): CitableText[] {
	return z.looseObject({ citableTexts: z.array(citableTextSchema).default([]) }).parse(value)
		.citableTexts;
}

/** The limitation codes of content that a capture counts but does not read: `evidence.UnreadContent` owns them. */
const UNREAD_CONTENT: ReadonlySet<string> = new Set(["IMAGE", "MEDIA", "EMBED", "WIDGET"]);

/** Primary readiness is not the file inventory: a folder also holds permitted work from other areas. */
export function folderCitationIndex(value: unknown): {
	availableSourceKinds: Set<string>;
	/** Sources captured whole: only a search of one of these can show that it lacks something. */
	completeSourceKinds: Set<string>;
	/** Sources that the capture marks as less than whole. A source known only from its files is not one. */
	partialSourceKinds: Set<string>;
	/**
	 * Partial sources whose capture left out only content it does not read as text. A search of one can bound its claim
	 * to the text; admission checks that the result names that content as the limit.
	 */
	unreadOnlySourceKinds: Set<string>;
	/**
	 * How much of the work the sender put into a source, where the sender can say so: `evidence.SourceExtent` owns
	 * the values. A source with an extent can still be captured whole.
	 */
	sourceExtents: Map<string, string>;
	sourceFileSources: Map<string, string>;
	/**
	 * Files that the capture derived for scripts, by path: a script reads one, a session is not required to, and no
	 * citation names one.
	 */
	derivedFileSources: Map<string, string>;
	citationCapabilities: Map<string, CitationCapabilities>;
} {
	const manifest = z
		.looseObject({
			sources: z.array(
				z.looseObject({
					kind: z.string(),
					state: z.looseObject({
						availability: z.string(),
						completeness: z.string().optional(),
						limitations: z.array(z.string()).optional(),
						extent: z.string().optional(),
					}),
					citation: z.strictObject({
						side: z.enum(["REQUIRED", "OPTIONAL", "FORBIDDEN"]),
						commit: z.enum(["REQUIRED", "OPTIONAL", "FORBIDDEN"]),
					}),
				}),
			),
			files: z.array(
				z.looseObject({
					kind: z.string(),
					file: z.looseObject({ path: relativePath }),
					derivedForScripts: z.boolean().optional(),
				}),
			),
		})
		.parse(value);
	const availableSourceKinds = new Set<string>();
	const completeSourceKinds = new Set<string>();
	const partialSourceKinds = new Set<string>();
	const unreadOnlySourceKinds = new Set<string>();
	const sourceExtents = new Map<string, string>();
	const sourceFileSources = new Map<string, string>();
	const derivedFileSources = new Map<string, string>();
	const citationCapabilities = new Map<string, CitationCapabilities>();
	for (const source of manifest.sources) {
		citationCapabilities.set(source.kind, source.citation);
		if (source.state.availability === "AVAILABLE") {
			availableSourceKinds.add(source.kind);
			if (source.state.extent !== undefined) {
				sourceExtents.set(source.kind, source.state.extent);
			}
			if (source.state.completeness === "COMPLETE") {
				completeSourceKinds.add(source.kind);
			} else if (source.state.completeness !== undefined) {
				partialSourceKinds.add(source.kind);
				const limitations = source.state.limitations ?? [];
				if (
					source.state.completeness === "PARTIAL" &&
					limitations.length > 0 &&
					limitations.every((code) => UNREAD_CONTENT.has(code))
				) {
					unreadOnlySourceKinds.add(source.kind);
				}
			}
		}
	}
	for (const entry of manifest.files) {
		if (sourceFileSources.has(entry.file.path) || derivedFileSources.has(entry.file.path)) {
			throw new Error("Folder index: duplicate sourceFile path");
		}
		// Composed views have no per-record identity; cite their canonical source files instead.
		if (entry.file.path.startsWith("inputs/history/")) {
			continue;
		}
		if (entry.derivedForScripts === true) {
			derivedFileSources.set(entry.file.path, entry.kind);
			continue;
		}
		sourceFileSources.set(entry.file.path, entry.kind);
		availableSourceKinds.add(entry.kind);
	}
	return {
		availableSourceKinds,
		completeSourceKinds,
		partialSourceKinds,
		unreadOnlySourceKinds,
		sourceExtents,
		sourceFileSources,
		derivedFileSources,
		citationCapabilities,
	};
}
