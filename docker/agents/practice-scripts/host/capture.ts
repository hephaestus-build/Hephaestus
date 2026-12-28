/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { createHash } from "node:crypto";
import { readFile, realpath, stat } from "node:fs/promises";
import nodePath from "node:path";

import { z } from "zod";

import { parseDiff } from "../kits/scm/diff-parser.ts";
import { spawnedLines } from "../kits/scm/grep.ts";
import { DIFF_SOURCE, TREE_SOURCE } from "../kits/scm/sources.ts";
import type { EvidenceQuote } from "../lib/result.ts";
import {
	matchesIdentity,
	changePaths as listChangePaths,
	primaryRecord,
	type CapturedRecord,
	type WorkFile,
	type WorkMatch,
} from "../lib/work.ts";
import { SOURCES, type Json, type Source } from "../lib/workflow.ts";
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
				completeness: z.string().optional(),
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
const sourceKind = z.enum(SOURCES);
const FIRST_SOURCES: readonly Source[] = [
	DIFF_SOURCE,
	"scm.pull-request.core",
	"scm.linked-work-items",
	"scm.review-threads",
	"scm.pull-request.comments",
	"scm.general-review-comments",
	"scm.pull-request.checks",
];
const sourceOrder = new Map(
	[...new Set([...FIRST_SOURCES, ...SOURCES])].map((source, order) => [source, order]),
);
const sectionOrder = (entry: TextEntry) =>
	sourceOrder.get(sourceKind.parse(entry.source)) ?? SOURCES.length;
const linkedPath = z.object({ workItems: z.array(z.object({ path: z.string().optional() })) });
const bodyRecord = z.object({ body: z.string().nullish() });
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
	PART_OF_PAGE: "only a part of the page was sent. Nothing is known about the rest.",
	NOT_KNOWN: "it is not known whether the whole page was sent.",
} as const;

export async function openCapture(folder: string) {
	const root = await realpath(folder);
	async function inside(file: string) {
		const full = await realpath(nodePath.join(root, stagedPath.parse(file)));
		if (
			!full.startsWith(root + nodePath.sep) ||
			nodePath.relative(root, full).split(nodePath.sep).includes(".git")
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
	let patchFiles: Promise<ReturnType<typeof parseDiff>> | undefined;
	async function addedLines(entry: TextEntry) {
		if (
			entry.source !== DIFF_SOURCE ||
			entry.side !== "NEW" ||
			!entry.stagedPath.startsWith("context/citable/new/")
		) {
			return;
		}
		patchFiles ??= (async () => {
			const patch = all.find(
				(candidate) =>
					candidate.source === DIFF_SOURCE &&
					["change.json#/diff", "diff.patch"].includes(contextName(candidate.path)),
			);
			return parseDiff(patch === undefined ? "" : await read(patch));
		})();
		const files = await patchFiles;
		return files.get(entry.path)?.addedLines;
	}
	async function checkEvidence(
		practice: ReviewPractice,
		evidence: EvidenceQuote,
	): Promise<CheckedEvidence> {
		const allowed = new Set<string>(practice.sources.map(({ kind }) => kind));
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
			const added = await addedLines(entry);
			for (
				let offset = text.indexOf(evidence.quote);
				offset !== -1;
				offset = text.indexOf(evidence.quote, offset + 1)
			) {
				const line = text.slice(0, offset).split("\n").length;
				matches.push({
					...evidence,
					added: [...(added?.keys() ?? [])].some(
						(row) => row >= line && row < line + evidence.quote.split("\n").length,
					),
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
		const declared = new Set<string>(sources);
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
		const equivalents = new Map<string, string[]>();
		const served = new Map<string, TextEntry>();
		const mark = (entry: TextEntry) => {
			observations.add(entry.path);
			for (const equivalent of equivalents.get(entry.path) ?? []) {
				observations.add(equivalent);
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
			const text = await read(entry);
			const found = serve(entry, text);
			if (name === "linked_work_items.json") {
				const linked = linkedPath.parse(JSON.parse(text));
				const paths = new Set(linked.workItems.map((item) => item.path));
				equivalents.set(
					entry.path,
					allowed
						.filter(
							(candidate) =>
								candidate.source === entry.source &&
								paths.has(`context/${contextName(candidate.path)}`),
						)
						.map((candidate) => candidate.path),
				);
			}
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
		const emptySources = new Set<Source>();
		const opened = new Set<Source>();
		const omitted = new Map<Source, string>();
		const changeRead = new Set<string>();
		let readChange = false;
		let listedChange = false;
		let servedList = false;
		let changePaths: readonly string[] = [];
		let availableToRead: readonly string[] = [];
		const searches = new Set<string>();
		async function getSections(entry: TextEntry): Promise<Section[]> {
			const text = await read(entry);
			const name = contextName(entry.path);
			const lines = text.split("\n");
			const source = sourceKind.parse(entry.source);
			const message = /conversation_thread\.json#\/messages\/(?<turn>\d+)\/text$/u.exec(name);
			if (message !== null && primary !== undefined) {
				const thread = z
					.object({
						messages: z.array(
							z.object({
								accountId: z.string().nullish(),
								authorLogin: z.string().optional(),
								authorName: z.string().optional(),
								author: z.string().nullish(),
							}),
						),
					})
					.parse(frozenItem);
				const turn = thread.messages[Number(message.groups?.turn)];
				const writer = turn?.authorName ?? turn?.authorLogin ?? turn?.author ?? "unknown author";
				const yours = matchesIdentity(practice.identities, turn?.accountId, turn?.authorLogin);
				return [
					{
						path: entry.path,
						source,
						title: `Message by ${writer}${yours ? " (person of this review)" : ""}`,
						start: 1,
						lines,
					},
				];
			}
			const boundaries: { line: number; title: string; file?: string; generated?: boolean }[] = [];
			if (entry === patch) {
				for (const file of parseDiff(text).values()) {
					boundaries.push({
						line: file.heading - 1,
						title: file.header.slice(11),
						file: file.path,
						generated: file.generated,
					});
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
			return starts.map(({ line, title, file, generated }, index) => ({
				path: entry.path,
				source,
				title,
				file,
				start: line + 1,
				lines:
					generated === true
						? [`Generated file: ${file ?? ""}`]
						: lines.slice(line, starts[index + 1]?.line),
				diff: file !== undefined && generated !== true,
				generated,
				board: name.startsWith("snapshot/"),
			}));
		}

		const hasChatMessages =
			kind === "chat.thread" &&
			allowed.some((entry) => /conversation_thread\.json#\/messages\/\d+\/text$/u.test(entry.path));
		const canonical = allowed
			.filter((entry) => {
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
			})
			.toSorted(
				(left, right) =>
					sectionOrder(left) - sectionOrder(right) ||
					Number(contextName(left.path) === "commits.json") -
						Number(contextName(right.path) === "commits.json"),
			);
		const unitsOf = new Map(
			sources.map((source) => [source, canonical.filter((entry) => entry.source === source)]),
		);
		const answered = new Map<Source, Set<string>>();
		const plannedPieces = new Map<Source, Set<string>>();
		const selectedPaths = new Map<Source, Set<string>>();

		async function sectionsFor(wanted?: readonly Source[], signal?: AbortSignal) {
			const selected =
				wanted ?? sources.filter((source) => source !== TREE_SOURCE || kind === "scm.file");
			for (const source of selected) {
				assertSource(source);
			}
			const result: Section[] = [];
			for (const item of canonical) {
				signal?.throwIfAborted();
				if (selected.some((source) => source === item.source)) {
					result.push(...(await getSections(item)));
				}
			}
			return result;
		}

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
							evidence: { path: entry.path, line: data.line_number, quote: text, added: false },
							mine: false,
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
			if (
				declared.has(TREE_SOURCE) &&
				(files.length > 0 || availability.get(TREE_SOURCE)?.content === "EMPTY")
			) {
				searches.add(pattern);
			}
			return matches;
		}

		let words: Promise<string[]> | undefined;

		return {
			sources,
			references: () => {
				const paths = allowed.flatMap((entry) => [entry.path, entry.stagedPath]);
				return paths.flatMap((path) => {
					const file = path.split("#")[0] ?? path;
					return [path, file, contextName(file), nodePath.posix.basename(file)];
				});
			},
			rawText: async () => {
				words ??= Promise.all(canonical.map(read));
				return words;
			},
			/** What `work.parts()` gives without a choice. The repository is what the change lives in, not the reviewed work. */
			reviewed:
				assigned === undefined ? sources.filter((source) => source !== TREE_SOURCE) : sources,
			record,
			async initial() {
				const witnessText = witness === undefined ? undefined : await read(witness);
				const diffText = patch === undefined ? undefined : await read(patch);
				const diffFiles = diffText === undefined ? undefined : parseDiff(diffText);
				availableToRead =
					diffFiles === undefined
						? []
						: [...diffFiles.values()].filter(({ generated }) => !generated).map(({ path }) => path);
				const diff = patch === undefined || diffText === undefined ? null : serve(patch, diffText);
				const list =
					diff === null && patch !== undefined && diffText !== undefined
						? listChangePaths({ path: patch.path, text: diffText }, diffFiles)
						: undefined;
				const listedPaths =
					list === undefined || Buffer.byteLength(JSON.stringify(list)) > MAX_PROGRAM_READ_BYTES
						? undefined
						: list;
				servedList ||= diff !== null || listedPaths !== undefined;
				const primaryText = primary === undefined ? undefined : await read(primary);
				if (
					primary !== undefined &&
					primaryText !== undefined &&
					(kind === "scm.pull_request" || kind === "scm.issue")
				) {
					const description = allowed.find(
						(entry) =>
							entry.source === primary.source && contextName(entry.path) === "description.md",
					);
					const body = bodyRecord.safeParse(JSON.parse(primaryText));
					if (
						description !== undefined &&
						body.success &&
						(body.data.body ?? "") === (await read(description))
					) {
						equivalents.set(primary.path, [description.path]);
					}
				}
				return {
					primary:
						primary === undefined || primaryText === undefined ? null : serve(primary, primaryText),
					itemEvidence:
						witness === undefined
							? undefined
							: {
									path: witness.path,
									line: 1,
									added: false,
									quote: witnessText?.split("\n").find((line) => line.trim() !== "") ?? "",
								},
					diff,
					listedPaths,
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
						...(state.extent === undefined || state.extent === "WHOLE_PAGE"
							? []
							: [`${source}: ${EXTENTS[state.extent]}`]),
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
					mine: false,
					evidence: { path: entry.path, line: index + 1, quote: line, added: false },
				}));
				if (Buffer.byteLength(JSON.stringify(lines)) > MAX_PROGRAM_READ_BYTES) {
					throw new Error(`${path} is too large for a program read. Use work.parts().`);
				}
				mark(entry);
				return { path: entry.path, lines };
			},
			grep: programSearch,
			async paths(wanted?: readonly Source[]) {
				const sections = await sectionsFor(wanted);
				return [...new Set(sections.map((item) => item.file ?? item.path))];
			},
			markListed() {
				if (!servedList) {
					throw new Error("The program did not read the changed paths.");
				}
				listedChange = true;
			},
			markChange(paths: readonly string[]) {
				if (patch === undefined) {
					throw new Error("The capture has no change.");
				}
				readChange = true;
				for (const path of paths) {
					changeRead.add(path);
				}
				changePaths = availableToRead.filter((path) => !changeRead.has(path));
			},
			async parts(wanted?: readonly Source[], keep?: readonly string[], signal?: AbortSignal) {
				const sections = await sectionsFor(wanted, signal);
				const selection = keep === undefined ? undefined : new Set(keep);
				const assembled = sections.filter(
					(item) =>
						item.generated === true ||
						selection === undefined ||
						selection.has(item.file ?? item.path),
				);
				for (const source of wanted ?? sources) {
					const allPaths = new Set(
						sections
							.filter((item) => item.source === source && item.generated !== true)
							.map((item) => item.file ?? item.path),
					);
					const kept = selectedPaths.get(source) ?? new Set<string>();
					for (const path of allPaths) {
						if (selection === undefined || selection.has(path)) {
							kept.add(path);
						}
					}
					selectedPaths.set(source, kept);
					const omittedCount = allPaths.size - kept.size;
					if (omittedCount > 0) {
						omitted.set(source, `${omittedCount} of ${allPaths.size} files`);
					} else {
						omitted.delete(source);
					}
					if (sections.some((item) => item.source === source)) {
						opened.add(source);
					}
					if (availability.get(source)?.content === "EMPTY") {
						emptySources.add(source);
					}
				}
				if (assembled.length > 0) {
					for (const source of emptySources) {
						if (
							(wanted ?? sources).includes(source) &&
							!assembled.some((item) => item.source === source)
						) {
							assembled.push({
								source,
								path: source,
								title: source,
								start: 1,
								lines: [`${source}: none`],
							});
						}
					}
				}
				const planned = packParts(assembled, partBytes);
				for (const part of planned) {
					parts.set(part.id, part);
					for (const piece of part.pieces) {
						const keys = plannedPieces.get(piece.source) ?? new Set<string>();
						keys.add(piece.key);
						plannedPieces.set(piece.source, keys);
					}
				}
				return planned.map(({ id, title, sources: partSources, paths, characters, pieces }) => ({
					id,
					title,
					sources: partSources,
					paths,
					characters,
					bytes: pieces.reduce((sum, piece) => sum + Buffer.byteLength(piece.text) + 2, 0),
				}));
			},
			resolveParts(ids: readonly string[]) {
				const order = new Map([...parts.keys()].map((id, index) => [id, index]));
				return [...new Set(ids)]
					.toSorted((a, b) => (order.get(a) ?? 0) - (order.get(b) ?? 0))
					.map((id) => {
						const part = parts.get(id);
						if (part === undefined) {
							throw new Error(`Unknown work part ${id}.`);
						}
						return part;
					});
			},
			observeParts(acceptedParts: readonly PackedPart[], searched: readonly string[]) {
				for (const pattern of searched) {
					searches.add(pattern);
				}
				for (const part of acceptedParts) {
					for (const piece of part.pieces) {
						const keys = answered.get(piece.source) ?? new Set<string>();
						keys.add(piece.key);
						answered.set(piece.source, keys);
					}
				}
			},
			searches: () => [...searches],
			snapshot(): SourcesRead {
				const reads: [Source, SourcesRead[string]][] = [];
				for (const source of sources) {
					const units = unitsOf.get(source) ?? [];
					const cut = opened.has(source);
					let leftOut = cut ? omitted.get(source) : undefined;
					if (!cut && source === DIFF_SOURCE && readChange && changePaths.length > 0) {
						leftOut = `${changePaths.length} of ${availableToRead.length} files`;
					}
					const programRead = [...observations].some((entry) => readUnits.get(entry) === source);
					// A scan sees only its own file, so a search there says nothing about the repository.
					const searched = source === TREE_SOURCE && assigned === undefined ? [...searches] : [];
					const readDiff = source === DIFF_SOURCE && readChange;
					const listed = source === DIFF_SOURCE && listedChange && !cut && !readDiff;
					if (
						!cut &&
						!programRead &&
						!readDiff &&
						!listed &&
						searched.length === 0 &&
						!emptySources.has(source)
					) {
						continue;
					}
					const planned = plannedPieces.get(source);
					const seen = answered.get(source);
					const readAllChange = readDiff && (changeRead.size > 0 || availableToRead.length === 0);
					const whole = cut
						? planned !== undefined &&
							seen !== undefined &&
							[...planned].every((piece) => seen.has(piece)) &&
							(leftOut === undefined || (selectedPaths.get(source)?.size ?? 0) > 0)
						: units.length > 0 &&
							units.every(
								(entry) =>
									observations.has(entry.path) ||
									(entry === patch && readAllChange) ||
									(kind === "chat.thread" &&
										primary !== undefined &&
										observations.has(primary.path)),
							);
					const gaps = availability.get(source)?.limitations;
					const state = whole || (!cut && emptySources.has(source)) ? "WHOLE" : "PART";
					reads.push([
						source,
						{
							state: listed ? "LISTED" : state,
							...(leftOut === undefined ? {} : { leftOut }),
							...(gaps === undefined ? {} : { gaps }),
							...(searched.length === 0 ? {} : { searched }),
						},
					]);
				}
				return Object.fromEntries(reads);
			},
		};
	}
	function entriesCutOff(source: string) {
		const state = availability.get(source);
		return (
			state?.completeness === "PARTIAL" &&
			(state.limitations.length === 0 ||
				state.limitations.some(
					(code) =>
						!/(?:PICTURE|IMAGE|DRAWING)/u.test(code) && code !== "DECISION_HISTORY_INCOMPLETE",
				))
		);
	}
	return {
		scope,
		checkEvidence,
		entriesCutOff,
		capturedPart: (source: string) =>
			entriesCutOff(source) || availability.get(source)?.extent === "PART_OF_PAGE",
	};
}
export type Capture = Awaited<ReturnType<typeof openCapture>>;
