/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { createHash } from "node:crypto";
import { readFile, realpath, stat } from "node:fs/promises";
import paths from "node:path";

import { z } from "zod";

import { spawnedLines } from "../kits/scm/grep.ts";
import { DIFF_SOURCE, TREE_SOURCE } from "../kits/scm/sources.ts";
import type { Evidence } from "../lib/result.ts";
import { primaryRecord, type CapturedRecord, type WorkFile, type WorkMatch } from "../lib/work.ts";
import type { Json } from "../lib/workflow.ts";
import type { CheckedEvidence, ReviewPractice, SourcesRead } from "./contract.ts";
import { packParts, type PackedPart, type Section } from "./parts.ts";

const stagedPath = z
	.string()
	.refine(
		(value) =>
			!/[\\:\p{Cc}]/u.test(value) &&
			value
				.split("/")
				.every((part) => part !== "" && part !== "." && part !== ".." && part !== ".git"),
	);
const digest = z.string().regex(/^[0-9a-f]{64}$/u);
const manifestSchema = z.object({
	sources: z.array(
		z.object({
			kind: z.string(),
			state: z.object({
				availability: z.string(),
				content: z.string().optional(),
				limitations: z.array(z.string()).default([]),
				extent: z.enum(["WHOLE_PAGE", "PART_OF_PAGE", "NOT_KNOWN"]).optional(),
			}),
		}),
	),
	files: z.array(
		z.object({
			kind: z.string(),
			file: z.object({
				path: z.union([stagedPath, z.literal("repos/reviewed/.git/HEAD")]),
				sha256: digest.optional(),
			}),
			derivedForScripts: z.boolean().optional(),
		}),
	),
	citableTexts: z
		.array(
			z.object({
				source: z.string(),
				path: z.string(),
				stagedPath,
				side: z.enum(["NEW", "OLD"]),
				sha256: digest,
			}),
		)
		.default([]),
});

export function hash(text: string | Buffer): string {
	return createHash("sha256").update(text).digest("hex");
}

interface TextEntry {
	source: string;
	path: string;
	stagedPath: string;
	side: "NEW" | "OLD";
	sha256?: string;
	derived?: boolean;
}

const contextPaths = ["inputs/context/", "context/"];
const contextName = (name: string) => {
	const prefix = contextPaths.find((candidate) => name.startsWith(candidate));
	return prefix === undefined ? name : name.slice(prefix.length);
};
const MAX_TEXT_BYTES = 16 * 1024 * 1024;
const MAX_PROGRAM_READ_BYTES = 245_760;
const MAX_SEARCH_MATCHES = 1000;

const SOURCES_OF_RECORD: Readonly<Record<string, string>> = {
	"commits.json": "scm.pull-request.core",
	"linked_work_items.json": "scm.linked-work-items",
	"comments.json": "scm.pull-request.comments",
	"general_comments.json": "scm.general-review-comments",
	"review_threads.json": "scm.review-threads",
	"checks.json": "scm.pull-request.checks",
	"document.md": "docs.document.core",
};

const boardGaps = z.object({
	limitations: z.array(z.object({ code: z.string(), count: z.int() })).default([]),
});
const gapWords = (code: string) => code.toLowerCase().replaceAll("_", " ");
const EXTENTS = {
	WHOLE_PAGE: "one whole page was sent. Other pages of the file were not sent.",
	PART_OF_PAGE: "only a part of the page was sent. Nothing is known about the rest.",
	NOT_KNOWN: "it is not known whether the whole page was sent.",
} as const;

export async function openCapture(folder: string) {
	const root = await realpath(folder);
	async function inside(file: string) {
		const full = await realpath(paths.join(root, stagedPath.parse(file)));
		if (
			!full.startsWith(root + paths.sep) ||
			paths.relative(root, full).split(paths.sep).includes(".git")
		) {
			throw new Error(`${file} lies outside the captured work.`);
		}
		return full;
	}
	async function bytes(file: string, limit: number): Promise<Buffer> {
		const full = await inside(file);
		const size = await stat(full);
		if (!size.isFile() || size.size > limit) {
			throw new Error(`${file} exceeds the capture read limit of ${limit} bytes.`);
		}
		return readFile(full);
	}
	const document = await bytes("INDEX.json", MAX_TEXT_BYTES);
	const manifest = manifestSchema.parse(JSON.parse(document.toString()));
	const entries = new Map<string, TextEntry>();
	for (const text of manifest.citableTexts) {
		entries.set(`${text.source}\0${text.side}\0${text.path}`, text);
	}
	for (const { kind, file, derivedForScripts } of manifest.files) {
		const key = `${kind}\0NEW\0${file.path}`;
		if (
			file.path === "repos/reviewed/.git/HEAD" ||
			file.path.startsWith("inputs/history/") ||
			entries.has(key) ||
			contextPaths.some((prefix) => file.path.startsWith(`${prefix}citable-records/`)) ||
			file.path.startsWith("context/citable/") ||
			(kind === TREE_SOURCE && derivedForScripts !== true)
		) {
			continue;
		}
		entries.set(key, {
			source: kind,
			path: file.path,
			stagedPath: file.path,
			side: "NEW",
			sha256: file.sha256,
			derived: derivedForScripts,
		});
	}
	const all = [...entries.values()].toSorted((left, right) =>
		left.path.localeCompare(right.path, "en"),
	);
	const availability = new Map(manifest.sources.map(({ kind, state }) => [kind, state]));
	const available = (source: string) => availability.get(source)?.availability === "AVAILABLE";
	async function read(entry: TextEntry) {
		const data = await bytes(entry.stagedPath, MAX_TEXT_BYTES);
		if (entry.sha256 !== undefined && hash(data) !== entry.sha256) {
			throw new Error(`The captured copy of ${entry.path} changed.`);
		}
		return new TextDecoder("utf-8", { fatal: true }).decode(data);
	}
	async function checkEvidence(
		practice: ReviewPractice,
		evidence: Evidence,
	): Promise<CheckedEvidence> {
		const allowed = new Set(practice.sources.map(({ kind }) => kind));
		const matches = [];
		for (const entry of all) {
			if (
				entry.derived === true ||
				(entry.path !== evidence.path && entry.stagedPath !== evidence.path) ||
				!allowed.has(entry.source) ||
				entry.side !== (evidence.removed === true ? "OLD" : "NEW")
			) {
				continue;
			}
			const text = await read(entry);
			for (
				let offset = text.indexOf(evidence.quote);
				offset !== -1;
				offset = text.indexOf(evidence.quote, offset + 1)
			) {
				const line = text.slice(0, offset).split("\n").length;
				matches.push({
					...evidence,
					source: entry.source,
					path: entry.path,
					line,
					endLine: line + evidence.quote.split("\n").length - 1,
				});
			}
		}
		const at = matches.filter(({ line }) => line === evidence.line);
		const unique = at.length === 1 ? at[0] : undefined;
		const place = matches.length === 1 ? matches[0] : unique;
		return place === undefined
			? {
					refused:
						matches.length > 0
							? `The quote in ${evidence.path} needs a unique line.`
							: `The quote is absent from ${evidence.path}.`,
				}
			: { place };
	}

	function scope(practice: ReviewPractice, kind: string, frozenItem: Json, partBytes: number) {
		const sources = practice.sources.map((source) => source.kind);
		const declared = new Set(sources);
		const assigned =
			kind === "scm.file" ? z.object({ path: z.string() }).parse(frozenItem).path : undefined;
		const allowed = all.filter(
			(entry) =>
				declared.has(entry.source) &&
				available(entry.source) &&
				(assigned === undefined ||
					entry.source !== TREE_SOURCE ||
					entry.derived === true ||
					entry.path === assigned),
		);

		const observations = new Set<string>();
		const served = new Map<string, TextEntry>();
		const mark = (entry: TextEntry) => observations.add(entry.path);
		const whole = (source: string) => {
			if (declared.has(source) && available(source)) {
				observations.add(`source:${source}`);
			}
		};
		function assertSource(source: string) {
			if (!declared.has(source)) {
				throw new Error(`The practice does not declare the source ${source}.`);
			}
		}
		function findRecord(name: string) {
			const matching = all.filter(
				(entry) => entry.side === "NEW" && contextName(entry.path) === name,
			);
			const declaredSource = matching[0]?.source ?? SOURCES_OF_RECORD[name];
			if (declaredSource === undefined) {
				return;
			}
			assertSource(declaredSource);
			return allowed.find((entry) => matching.includes(entry));
		}
		function serve(entry: TextEntry, text: string): CapturedRecord | null {
			if (Buffer.byteLength(text) > MAX_PROGRAM_READ_BYTES) {
				return null;
			}
			served.set(entry.path, entry);
			return { path: entry.path, text };
		}
		async function record(name: string) {
			const entry = findRecord(name);
			if (entry === undefined) {
				return null;
			}
			const found = serve(entry, await read(entry));
			if (found === null) {
				throw new Error(`${name} is too large for a program read. Use work.parts().`);
			}
			return found;
		}
		const patch = allowed.find(
			(item) =>
				item.source === DIFF_SOURCE &&
				(contextName(item.path) === "change.json#/diff" || contextName(item.path) === "diff.patch"),
		);
		const recordName = primaryRecord(kind);
		const primary = allowed.find(
			(entry) => entry.derived !== true && contextName(entry.path) === recordName,
		);
		const witness =
			assigned === undefined
				? allowed.find(
						(entry) => entry.derived !== true && contextName(entry.path).startsWith("snapshot/"),
					)
				: allowed.find((entry) => entry.source === TREE_SOURCE && entry.path === assigned);
		const trees = allowed.filter((entry) => entry.source === TREE_SOURCE && entry.derived !== true);
		const newTexts = allowed.filter(
			(entry) =>
				entry.source === DIFF_SOURCE &&
				entry.side === "NEW" &&
				entry.stagedPath.startsWith("context/citable/new/"),
		);
		const files = declared.has(TREE_SOURCE) ? trees : newTexts;
		const readUnits = new Map(allowed.map((entry) => [entry.path, entry.source]));
		const parts = new Map<string, ReturnType<typeof packParts>[number]>();
		const emptySources = new Set<string>();
		const omitted = new Set<string>();
		async function getSections(entry: TextEntry): Promise<Section[]> {
			const text = await read(entry);
			const name = contextName(entry.path);
			const lines = text.split("\n");
			const message = /conversation_thread\.json#\/messages\/(?<turn>\d+)\/text$/u.exec(name);
			if (message !== null && primary !== undefined) {
				const thread = z
					.object({
						messages: z.array(
							z.object({
								authorLogin: z.string().optional(),
								authorName: z.string().optional(),
								author: z.string().nullish(),
							}),
						),
					})
					.parse(frozenItem);
				const turn = thread.messages[Number(message.groups?.turn)];
				const writer = turn?.authorLogin ?? turn?.authorName ?? turn?.author ?? "unknown author";
				return [
					{
						path: entry.path,
						source: entry.source,
						title: `Message by ${writer}`,
						start: 1,
						lines,
					},
				];
			}
			const boundaries: { line: number; title: string }[] = [];
			if (entry === patch) {
				for (const [index, line] of lines.entries()) {
					if (line.startsWith("diff --git ")) {
						boundaries.push({ line: index, title: line.slice(11) });
					}
				}
			} else if (name === "document.md") {
				let fence: string | undefined;
				for (const [index, line] of lines.entries()) {
					const delimiter = /^ {0,3}(?<fence>`{3,}|~{3,})/u.exec(line)?.groups?.fence;
					if (
						delimiter !== undefined &&
						(fence === undefined ||
							(delimiter.startsWith(fence.charAt(0)) && delimiter.length >= fence.length))
					) {
						fence = fence === undefined ? delimiter : undefined;
					} else if (fence === undefined && /^ {0,3}#{1,6}\s/u.test(line)) {
						boundaries.push({ line: index, title: line.trim().replace(/^#+\s+/u, "") });
					}
				}
			} else if (name.startsWith("snapshot/")) {
				const board = allowed.find(
					(candidate) => candidate.derived === true && contextName(candidate.path) === "board.json",
				);
				if (board !== undefined) {
					const shape = z
						.object({
							text: z.string(),
							elements: z.array(
								z.object({
									kind: z.string(),
									text: z.string().optional(),
									firstLine: z.int().positive(),
								}),
							),
						})
						.parse(JSON.parse(await read(board)));
					if (shape.text === name) {
						boundaries.push(
							...shape.elements
								.filter(
									(element) => element.kind === "section" && element.firstLine <= lines.length,
								)
								.map((element) => ({ line: element.firstLine - 1, title: element.text ?? name })),
						);
					}
				}
			}
			const starts = boundaries
				.toSorted((a, b) => a.line - b.line)
				.filter((boundary, index, list) => index === 0 || boundary.line !== list[index - 1]?.line);
			if (starts[0]?.line !== 0) {
				starts.unshift({ line: 0, title: name });
			}
			return starts.map(({ line, title }, index) => ({
				path: entry.path,
				source: entry.source,
				title,
				start: line + 1,
				lines: lines.slice(line, starts[index + 1]?.line),
			}));
		}

		const hasChatMessages =
			kind === "chat.thread" &&
			allowed.some((entry) => /conversation_thread\.json#\/messages\/\d+\/text$/u.test(entry.path));
		const canonical = allowed.filter((entry) => {
			const name = contextName(entry.path);
			if (
				entry.derived === true ||
				entry.side === "OLD" ||
				(name === "change.json" && patch !== undefined)
			) {
				return false;
			}
			if (entry.source === DIFF_SOURCE && entry.stagedPath.startsWith("context/citable/")) {
				return false;
			}
			if (hasChatMessages && /conversation_thread\.json(?:#|$)/u.test(name)) {
				return /#\/messages\/\d+\/text$/u.test(name);
			}
			return !name.includes("#/") || entry === patch;
		});
		const unitsOf = new Map(
			sources.map((source) => [source, canonical.filter((entry) => entry.source === source)]),
		);
		const answered = new Map<string, Set<string>>();
		const plannedFiles = new Map<string, Set<string>>();

		async function programSearch(pattern: string, flags: string, signal: AbortSignal) {
			if (!declared.has(TREE_SOURCE)) {
				assertSource(DIFF_SOURCE);
			}
			if (/[dsvy]/u.test(flags)) {
				throw new Error("work.grep() supports line searches and the i, g, m and u flags.");
			}
			const matches: WorkMatch[] = [];
			const output = z.object({
				type: z.literal("match"),
				data: z.object({
					path: z.object({ text: z.string() }),
					line_number: z.int().positive(),
					lines: z.object({ text: z.string() }),
				}),
			});
			for (let offset = 0; offset < files.length; offset += 256) {
				const batch = files.slice(offset, offset + 256);
				const byPath = new Map(
					await Promise.all(
						batch.map(async (entry) => [await inside(entry.stagedPath), entry] as const),
					),
				);
				await spawnedLines(
					[
						"rg",
						"--no-config",
						"--engine=auto",
						"--json",
						"--hidden",
						"--no-ignore",
						...(flags.includes("i") ? ["-i"] : []),
						"--",
						pattern,
						...byPath.keys(),
					],
					(line) => {
						const row = output.safeParse(JSON.parse(line));
						if (!row.success) {
							return true;
						}
						const { data } = row.data;
						const entry = byPath.get(data.path.text);
						if (entry === undefined) {
							throw new Error("The search returned a path outside the capture.");
						}
						const text = data.lines.text.replace(/\r?\n$/u, "");
						matches.push({
							path: entry.path,
							text,
							number: data.line_number,
							evidence: { path: entry.path, line: data.line_number, quote: text },
						});
						return matches.length <= MAX_SEARCH_MATCHES;
					},
					signal,
				);
				if (matches.length > MAX_SEARCH_MATCHES) {
					throw new Error("The search found more than 1000 lines. Use a narrower search.");
				}
			}
			if (Buffer.byteLength(JSON.stringify(matches)) > MAX_PROGRAM_READ_BYTES) {
				throw new Error("The search answer is too large. Use a narrower search.");
			}
			if (declared.has(TREE_SOURCE) && (files.length > 0 || emptySources.has(TREE_SOURCE))) {
				whole(TREE_SOURCE);
			}
			return matches;
		}

		return {
			sources,
			/** What `work.parts()` gives without a choice. The repository is what the change lives in, not the reviewed work. */
			reviewed:
				assigned === undefined ? sources.filter((source) => source !== TREE_SOURCE) : sources,
			record,
			async initial() {
				const witnessText = witness === undefined ? undefined : await read(witness);
				return {
					primary: primary === undefined ? null : serve(primary, await read(primary)),
					itemEvidence:
						witness === undefined
							? undefined
							: {
									path: witness.path,
									quote: witnessText?.split("\n").find((line) => line.trim() !== "") ?? "",
								},
					diff: patch === undefined ? null : serve(patch, await read(patch)),
				};
			},
			/** What the capture lacks, one line for each declared source. */
			async gaps(): Promise<string[]> {
				const board = allowed.find(
					(entry) => entry.derived === true && contextName(entry.path) === "board.json",
				);
				const counts =
					board === undefined ? [] : boardGaps.parse(JSON.parse(await read(board))).limitations;
				return sources.flatMap((source) => {
					const state = availability.get(source);
					if (state?.availability !== "AVAILABLE") {
						return [`${source}: not captured. Nothing is known about it.`];
					}
					const lacks =
						board?.source === source && counts.length > 0
							? counts.map(({ code, count }) => `${gapWords(code)} ${count}`)
							: state.limitations.map(gapWords);
					return [
						...(lacks.length > 0 ? [`${source}: not captured: ${lacks.join(", ")}.`] : []),
						...(state.extent === undefined ? [] : [`${source}: ${EXTENTS[state.extent]}`]),
					];
				});
			},
			mark(path: string) {
				const entry = served.get(path);
				if (entry === undefined) {
					throw new Error(`The program did not read ${path}.`);
				}
				mark(entry);
			},
			async file(path: string): Promise<WorkFile | null> {
				if (!declared.has(TREE_SOURCE)) {
					assertSource(DIFF_SOURCE);
				}
				const entry = files.find((candidate) => candidate.path === path);
				if (entry === undefined) {
					return null;
				}
				const text = await read(entry);
				const lines = text.split("\n").map((line, index) => ({
					number: index + 1,
					text: line,
					evidence: { path: entry.path, line: index + 1, quote: line },
				}));
				if (Buffer.byteLength(JSON.stringify(lines)) > MAX_PROGRAM_READ_BYTES) {
					throw new Error(`${path} is too large for a program read. Use work.parts().`);
				}
				mark(entry);
				return { path: entry.path, lines };
			},
			grep: programSearch,
			async parts(wanted: readonly string[], atMost?: number, signal?: AbortSignal) {
				for (const source of wanted) {
					assertSource(source);
				}
				const requested = new Set(wanted);
				const assembled: Section[] = [];
				for (const item of canonical) {
					signal?.throwIfAborted();
					if (requested.has(item.source)) {
						assembled.push(...(await getSections(item)));
					}
				}
				const planned = packParts(assembled, partBytes);
				for (const part of planned) {
					parts.set(part.id, part);
					for (const piece of part.pieces) {
						const keys = plannedFiles.get(piece.path) ?? new Set<string>();
						keys.add(piece.key);
						plannedFiles.set(piece.path, keys);
					}
				}
				for (const source of requested) {
					if (unitsOf.get(source)?.length === 0 && availability.get(source)?.content === "EMPTY") {
						emptySources.add(source);
					}
				}
				const shown = atMost === undefined ? planned : planned.slice(0, atMost);
				for (const part of planned.slice(shown.length)) {
					for (const source of part.sources) {
						omitted.add(source);
					}
				}
				return {
					parts: shown.map((part) => ({
						id: part.id,
						title: part.title,
						sources: part.sources,
						characters: part.characters,
					})),
					omitted: planned.slice(shown.length).map(({ title }) => title),
				};
			},
			resolveParts(ids: readonly string[]) {
				return ids.map((id) => {
					const part = parts.get(id);
					if (part === undefined) {
						throw new Error(`Unknown work part ${id}.`);
					}
					return part;
				});
			},
			observeParts(acceptedParts: ReturnType<typeof packParts>, searched: ReadonlySet<string>) {
				for (const source of searched) {
					whole(source);
				}
				for (const part of acceptedParts) {
					for (const piece of part.pieces) {
						const keys = answered.get(piece.path) ?? new Set<string>();
						keys.add(piece.key);
						answered.set(piece.path, keys);
					}
				}
			},
			snapshot(
				proposed: readonly PackedPart[] = [],
				searched: ReadonlySet<string> = new Set(),
			): SourcesRead {
				const prospective = new Map<string, Set<string>>();
				for (const part of proposed) {
					for (const piece of part.pieces) {
						const keys = prospective.get(piece.path) ?? new Set(answered.get(piece.path));
						keys.add(piece.key);
						prospective.set(piece.path, keys);
					}
				}
				function readState(entry: TextEntry) {
					const planned = plannedFiles.get(entry.path);
					const seen = prospective.get(entry.path) ?? answered.get(entry.path);
					if (
						observations.has(entry.path) ||
						(seen !== undefined && [...(planned ?? [])].every((piece) => seen.has(piece)))
					) {
						return "WHOLE";
					}
					return seen === undefined ? "NONE" : "PART";
				}
				return Object.fromEntries(
					sources.map((source) => {
						const units = unitsOf.get(source) ?? [];
						const states = units.map(readState);
						const rawRead =
							observations.has(`source:${source}`) ||
							searched.has(source) ||
							emptySources.has(source) ||
							(states.length > 0 && states.every((state) => state === "WHOLE")) ||
							(kind === "chat.thread" &&
								primary?.source === source &&
								observations.has(primary.path));
						const anything =
							omitted.has(source) ||
							rawRead ||
							states.some((state) => state !== "NONE") ||
							[...observations].some((entry) => readUnits.get(entry) === source);
						// WHOLE is all that was captured. What the capture lacks is in `gaps`, and no agent can read it.
						if (rawRead && !omitted.has(source)) {
							return [source, "WHOLE"];
						}
						return [source, anything ? "PART" : "NONE"];
					}),
				);
			},
		};
	}
	return { scope, checkEvidence };
}
export type Capture = Awaited<ReturnType<typeof openCapture>>;
