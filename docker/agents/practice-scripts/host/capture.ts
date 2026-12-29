/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { createHash } from "node:crypto";
import { readFile, realpath, stat } from "node:fs/promises";
import nodePath from "node:path";

import { z } from "zod";

import { parseDiff } from "../kits/scm/diff-parser.ts";
import { spawnedLines } from "../kits/scm/grep.ts";
import { DIFF_SOURCE, FIRST_SOURCES, TREE_SOURCE } from "../kits/scm/sources.ts";

import {
	changePaths as listChangePaths,
	primaryRecord,
	type CapturedRecord,
	type WorkFile,
	type WorkMatch,
} from "../lib/work.ts";
import { SOURCES, type Json, type Source } from "../lib/workflow.ts";

import type { CallEnd } from "./contract.ts";
import { packParts, type PackedPart, type Section } from "./parts.ts";

/** The two Git files that a captured checkout brings. They say which commit it is, and no one quotes them. */
const checkoutPath = z.enum([
	"repos/reviewed/.git/HEAD",
	"repos/reviewed/.git/hephaestus-captured-refs",
]);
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
				path: z.union([stagedPath, checkoutPath]),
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
	const staged = new Set(manifest.citableTexts.map((text) => text.stagedPath));
	for (const text of manifest.citableTexts) {
		entries.set(`${text.source}\0${text.side}\0${text.path}`, text);
	}
	for (const { kind, file, derivedForScripts } of manifest.files) {
		const key = `${kind}\0NEW\0${file.path}`;
		if (
			checkoutPath.safeParse(file.path).success ||
			file.path.startsWith("inputs/history/") ||
			entries.has(key) ||
			// The file of a text that is already listed, such as one message of a thread.
			staged.has(file.path) ||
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
	function scope(
		sources: readonly Source[],
		kind: string,
		frozenItem: Json,
		partBytes: number,
		by: Readonly<Record<string, string>>,
	) {
		const assigned =
			kind === "scm.file" ? z.object({ path: z.string() }).parse(frozenItem).path : undefined;
		const allowed = all.filter(
			(entry) =>
				available(entry.source) &&
				(assigned === undefined ||
					entry.source !== TREE_SOURCE ||
					entry.derived === true ||
					entry.path === assigned),
		);

		const observations = new Set<string>();
		const equivalents = new Map<string, string[]>();
		/** The name of a text in the captured work. An agent also names it by the file that a tool opened. */
		function textPath(path: string) {
			if (allowed.some((entry) => entry.path === path)) {
				return path;
			}
			const file = nodePath.relative(folder, nodePath.resolve(folder, path.replace(/^@/u, "")));
			const entry = allowed.find((e) => e.path === file || e.stagedPath === file);
			return entry?.path ?? file.replace(/^repos\/reviewed\//u, "");
		}
		function markPath(path: string) {
			const entry = allowed.find((e) => e.path === path || e.stagedPath === path);
			if (entry) {
				mark(entry);
			} else {
				observations.add(path);
			}
		}
		function mark(entry: TextEntry) {
			observations.add(entry.path);
			for (const path of equivalents.get(entry.path) ?? []) {
				observations.add(path);
			}
		}
		function findRecord(name: string) {
			return allowed.find((entry) => entry.side === "NEW" && contextName(entry.path) === name);
		}
		function serve(entry: TextEntry, text: string): CapturedRecord | null {
			if (Buffer.byteLength(text) > MAX_PROGRAM_READ_BYTES) {
				return null;
			}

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
		const descriptor = primaryRecord(kind);
		const primary = allowed.find(
			(entry) =>
				entry.derived !== true &&
				entry.side === "NEW" &&
				entry.source === descriptor?.source &&
				!entry.stagedPath.startsWith("repos/reviewed/") &&
				contextName(entry.path) === descriptor.file,
		);
		const witness =
			assigned === undefined
				? allowed.find(
						(entry) => entry.derived !== true && contextName(entry.path).startsWith("snapshot/"),
					)
				: allowed.find((entry) => entry.source === TREE_SOURCE && entry.path === assigned);
		// The tree source also carries item.json and its fields. Only the checkout contains repository files.
		const trees = allowed.filter(
			(entry) =>
				entry.source === TREE_SOURCE &&
				entry.derived !== true &&
				entry.stagedPath.startsWith("repos/reviewed/"),
		);
		const newTexts = allowed.filter(
			(entry) =>
				entry.source === DIFF_SOURCE &&
				entry.side === "NEW" &&
				entry.stagedPath.startsWith("context/citable/new/"),
		);
		const files = trees.length > 0 ? trees : newTexts;
		const parts = new Map<string, PackedPart>();
		const seen = new Set<string>();
		const cache = new Map<TextEntry, Promise<Section[]>>();
		const sectionsOf = async (entry: TextEntry) => {
			const value = cache.get(entry) ?? getSections(entry);
			cache.set(entry, value);
			return value;
		};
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
				const author = by[turn?.accountId ?? ""] ?? by[turn?.authorLogin ?? ""];
				return [
					{
						path: entry.path,
						source,
						title: `Message by ${writer}${author === undefined ? "" : ` (${author})`}`,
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
		const canonical = (kind === "scm.repository" ? trees : allowed)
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
				return kind === "scm.repository" || !name.includes("#/") || entry === patch;
			})
			.toSorted(
				(left, right) =>
					sectionOrder(left) - sectionOrder(right) ||
					Number(contextName(left.path) === "commits.json") -
						Number(contextName(right.path) === "commits.json"),
			);
		async function sectionsFor(wanted?: readonly Source[], signal?: AbortSignal) {
			const selected =
				wanted ??
				sources.filter(
					(source) => source !== TREE_SOURCE || kind === "scm.file" || kind === "scm.repository",
				);
			const result: Section[] = [];
			for (const item of canonical) {
				signal?.throwIfAborted();
				if (!selected.some((source) => source === item.source)) {
					continue;
				}
				if (wanted === undefined && kind === "scm.repository" && item.source === TREE_SOURCE) {
					result.push({
						source: TREE_SOURCE,
						path: item.path,
						title: "Repository files",
						start: 1,
						lines: [],
						listing: true,
					});
				} else {
					result.push(...(await sectionsOf(item)));
				}
			}
			return result;
		}

		async function programSearch(pattern: string, flags: string, signal: AbortSignal) {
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
			for (const match of matches) {
				observations.add(match.path);
			}
			return matches;
		}

		return {
			record,
			async initial() {
				const witnessText = witness === undefined ? undefined : await read(witness);
				const diffText = patch === undefined ? undefined : await read(patch);
				const diffFiles = diffText === undefined ? undefined : parseDiff(diffText);
				const diff = patch === undefined || diffText === undefined ? null : serve(patch, diffText);
				const list =
					diff === null && patch !== undefined && diffText !== undefined
						? listChangePaths({ path: patch.path, text: diffText }, diffFiles)
						: undefined;
				const listedPaths =
					list === undefined || Buffer.byteLength(JSON.stringify(list)) > MAX_PROGRAM_READ_BYTES
						? undefined
						: list;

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
			mark: markPath,
			textPath,
			observeTools(tools: NonNullable<CallEnd["did"]>) {
				for (const { tool, on, failed } of tools) {
					if (failed || (tool !== "read" && tool !== "bash")) {
						continue;
					}
					const paths =
						tool === "read"
							? [on.replace(/^@/u, "")]
							: (on.match(/"[^"]+"|'[^']+'|[^\s;|&<>()'"]+/gu) ?? []);
					for (const token of paths) {
						const path = nodePath.relative(
							root,
							nodePath.resolve(root, token.replaceAll(/^['"]|['"]$/gu, "")),
						);
						markPath(path);
					}
				}
			},
			async file(path: string): Promise<WorkFile | null> {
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
			async paths(wanted?: readonly Source[]) {
				const sections = await sectionsFor(wanted);
				return [...new Set(sections.map((item) => item.file ?? item.path))];
			},
			markChange(paths: readonly string[]) {
				for (const path of paths) {
					observations.add(path);
				}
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
				const planned = packParts(assembled, partBytes);
				for (const part of planned) {
					parts.set(part.id, part);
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
			observeParts(answered: readonly PackedPart[]) {
				for (const part of answered) {
					for (const piece of part.pieces) {
						if (piece.generated !== true && piece.listing !== true) {
							seen.add(unit(piece));
						}
					}
				}
			},
			observations,
			seen,
			async reads() {
				const counts = new Map<
					Source,
					{ source: Source; read: number; of: number; missed?: string[] }
				>();
				for (const entry of canonical) {
					const full =
						observations.has(entry.path) ||
						(hasChatMessages &&
							primary !== undefined &&
							entry.source === primary.source &&
							observations.has(primary.path));

					const source = sourceKind.parse(entry.source);
					const totals: NonNullable<ReturnType<typeof counts.get>> = counts.get(source) ?? {
						source,
						read: 0,
						of: 0,
					};
					counts.set(source, totals);
					const count = (name: string, wasRead: boolean) => {
						totals.of += 1;
						if (wasRead) {
							totals.read += 1;
						} else if ((totals.missed?.length ?? 0) < 200) {
							(totals.missed ??= []).push(name);
						}
					};
					if (entry !== patch && !/document\.md$|snapshot\//u.test(entry.path)) {
						count(entry.path, full || seen.has(unit({ path: entry.path, start: 1 })));
						continue;
					}
					for (const section of await sectionsOf(entry)) {
						if (section.generated === true || (entry === patch && section.file === undefined)) {
							continue;
						}
						count(
							section.file ?? section.title,
							full ||
								seen.has(unit(section)) ||
								(section.file !== undefined && observations.has(section.file)),
						);
					}
				}
				// A declared source that nobody read shows as "0 of 5". Another source counts only when somebody read it.
				return [...counts.values()].filter(
					(count) => count.read > 0 || sources.includes(count.source),
				);
			},
		};
	}
	return { scope };
}
function unit({ path, start }: { path: string; start: number }) {
	return JSON.stringify([path, start]);
}
export type Capture = Awaited<ReturnType<typeof openCapture>>;
