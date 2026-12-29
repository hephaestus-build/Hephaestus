/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { findNodeAtLocation, parseTree } from "jsonc-parser";
import { z } from "zod";

import { readBoard, type Board } from "../kits/board/index.ts";
import { boardRecordSchema } from "../kits/board/records.ts";
import { threadRecordSchema } from "../kits/chat/records.ts";
import { documentRecordSchema } from "../kits/docs/records.ts";
import { readCapturedCommits } from "../kits/scm/change.ts";
import { parseDiff } from "../kits/scm/diff-parser.ts";
import {
	fileRecordSchema,
	issueRecordSchema,
	pullRequestRecordSchema,
} from "../kits/scm/records.ts";
import {
	readGeneralComments,
	readLinkedWorkItemCapture,
	readPullRequestChecks,
	readReviewComments,
	readReviewThreads,
} from "../kits/scm/review.ts";
import type { DiffFile } from "../kits/scm/types.ts";
import type { RecordReader } from "./core/record.ts";
import type { Evidence } from "./result.ts";
import type { Json, Part, Source, Work } from "./workflow.ts";

export interface CapturedRecord {
	path: string;
	text: string;
}

export type WithEvidence<T> = T & { evidence: Evidence; by?: string };

export interface WorkLine {
	number: number;
	text: string;
	evidence: Evidence;
	by?: string;
}

export interface WorkFile {
	path: string;
	lines: WorkLine[];
}

export interface WorkMatch extends WorkLine {
	path: string;
}

const recordFiles = {
	"scm.pull_request": "metadata.json",
	"scm.pull_request_review": "metadata.json",
	"scm.issue": "metadata.json",
	"scm.file": "file.json",
	"docs.document": "document.json",
	"chat.thread": "conversation_thread.json",
	"design.board": "board.json",
} as const;

export function primaryRecord(kind: string) {
	return Object.entries(recordFiles).find(([name]) => name === kind)?.[1];
}

export interface ChangePath {
	path: string;
	kind: DiffFile["kind"];
	generated: boolean;
	evidence: Evidence;
}

export function changePaths(record: CapturedRecord, files = parseDiff(record.text)): ChangePath[] {
	return [...files.values()].map(({ path, kind, generated, heading, header }) => ({
		path,
		kind,
		generated,
		evidence: { path: record.path, line: heading, quote: header },
	}));
}

export interface WorkPort {
	primary: CapturedRecord | null;
	item: Json;
	itemEvidence?: Evidence;
	diff: CapturedRecord | null;
	listedPaths?: readonly ChangePath[];

	mark: (name: string) => void;
	record: (name: string) => Promise<CapturedRecord | null>;
	file: (path: string) => Promise<WorkFile | null>;
	grep: (pattern: string, flags: string) => Promise<WorkMatch[]>;
	parts: (options: {
		sources?: readonly Source[];
		files?: (path: string) => boolean;
	}) => Promise<Part[]>;
	markChange: (paths: readonly string[]) => void;
}

const parsedRecords = new WeakMap<CapturedRecord, ReturnType<typeof parseTree>>();
function quote(
	record: CapturedRecord,
	line?: number,
	location?: readonly (string | number)[],
): Evidence {
	const lines = record.text.split("\n");
	let locationQuote: Evidence | undefined;
	if (location !== undefined) {
		if (!parsedRecords.has(record)) {
			parsedRecords.set(record, parseTree(record.text));
		}
		const root = parsedRecords.get(record);
		const node = root === undefined ? undefined : findNodeAtLocation(root, [...location]);
		if (node !== undefined) {
			const row = record.text.slice(0, node.offset).split("\n").length;
			const snippet = record.text
				.slice(node.offset, node.offset + node.length)
				.split("\n")[0]
				?.trim();
			if (snippet !== undefined && snippet !== "") {
				locationQuote = { path: record.path, line: row, quote: snippet };
			}
		}
	}
	if (locationQuote !== undefined) {
		return locationQuote;
	}
	const selected = line;
	const index =
		selected !== undefined && selected > 0 && (lines[selected - 1]?.trim() ?? "") !== ""
			? selected
			: lines.findIndex((text) => text.trim().length > 2) + 1;
	return {
		path: record.path,
		line: index || 1,
		quote: (lines[index - 1] ?? record.text).trim(),
	};
}

function linesOf(record: CapturedRecord): WorkLine[] {
	return record.text.split("\n").map((text, index) => ({
		number: index + 1,
		text,
		evidence: { path: record.path, line: index + 1, quote: text },
	}));
}

function atElement(element: Board["elements"][number], evidence: Evidence) {
	return (
		evidence.path === element.evidence.path &&
		evidence.line >= element.firstLine &&
		evidence.line <= element.lastLine
	);
}

function viewOf(port: WorkPort, people: Readonly<Record<string, string>>) {
	const lookup = (key: unknown) =>
		(typeof key === "string" || typeof key === "number") && Object.hasOwn(people, key)
			? people[key]
			: undefined;
	const by = (id: unknown, login: unknown) => lookup(id) ?? lookup(login);
	function primary() {
		if (port.primary === null) {
			throw new Error("The record is unavailable. Declare its source and check the capture.");
		}
		return port.primary;
	}
	function record<S extends z.ZodType<object>>(
		schema: S,
		writer?: keyof z.output<S>,
		account?: keyof z.output<S>,
	): WithEvidence<z.output<S>> {
		const captured = port.primary;
		if (captured === null && port.itemEvidence === undefined) {
			primary();
		}
		const value = schema.parse(captured === null ? port.item : JSON.parse(captured.text));
		if (captured !== null) {
			port.mark(captured.path);
		}
		return {
			...value,
			evidence:
				captured === null
					? (port.itemEvidence ?? { path: "", line: 1, quote: "" })
					: quote(captured),
			by: by(
				account === undefined ? undefined : value[account],
				writer === undefined ? undefined : value[writer],
			),
		};
	}

	// Mark a record after its reader parsed it and returned successfully.
	async function read<T>(
		run: (reader: RecordReader, captured: Map<string, CapturedRecord>) => Promise<T>,
	): Promise<T> {
		const captured = new Map<string, CapturedRecord>();
		const value = await run(
			{
				record: async (name) => {
					const found = await port.record(name);
					if (found === null) {
						return { status: "ABSENT" };
					}
					captured.set(name, found);
					return { status: "FOUND", text: found.text };
				},
			},
			captured,
		);
		for (const item of captured.values()) {
			port.mark(item.path);
		}
		return value;
	}

	function at<T>(
		value: T,
		captured: CapturedRecord | undefined,
		writer?: unknown,
		line?: number,
		location?: readonly (string | number)[],
		account?: unknown,
	): WithEvidence<T> {
		if (captured === undefined) {
			throw new Error("The record has no captured text.");
		}
		return { ...value, evidence: quote(captured, line, location), by: by(account, writer) };
	}
	const { file } = port;
	const grep = async (pattern: RegExp) => port.grep(pattern.source, pattern.flags);
	const patchAuthor = (() => {
		const author = z.object({ author_id: z.unknown(), author: z.unknown() }).safeParse(port.item);
		return author.success ? by(author.data.author_id, author.data.author) : undefined;
	})();
	const pr = {
		get record() {
			const value = record(pullRequestRecordSchema, "author", "author_id");
			return {
				...value,
				state: value.is_merged ? ("MERGED" as const) : value.state,
				mergedAt: value.merged_at,
			};
		},
		evidence: (field: keyof z.output<typeof pullRequestRecordSchema>) => {
			const captured = primary();
			port.mark(captured.path);
			return quote(captured, undefined, [field]);
		},
		change: {
			get paths() {
				const paths = port.diff === null ? port.listedPaths : changePaths(port.diff);
				if (paths === undefined) {
					return null;
				}

				return paths.map((path) => ({ ...path, by: patchAuthor }));
			},
			async fileNames() {
				const { paths } = pr.change;
				if (paths !== null) {
					return paths.map(({ path }) => path);
				}
				const parts = await port.parts({ sources: ["scm.pull-request.diff"] });
				return [...new Set(parts.flatMap((part) => part.paths))];
			},
			files(rule?: (path: string) => boolean) {
				if (port.diff === null) {
					if (port.listedPaths !== undefined) {
						throw new Error("The change is too large for a program read. Use work.parts().");
					}
					return null;
				}
				const files = [...parseDiff(port.diff.text)].filter(([path]) => rule?.(path) ?? true);
				port.markChange(files.map(([path]) => path));
				return files.map(([path, changed]) => {
					const lines = (values: Map<number, string>, removed?: true) =>
						new Map(
							[...values].map(([number, text]) => [
								number,
								{
									number,
									text,
									by: patchAuthor,
									evidence: {
										path,
										line: number,
										quote: text,
										change: removed ? ("removed" as const) : ("added" as const),
									},
								},
							]),
						);
					return {
						...changed,
						addedLines: lines(changed.addedLines),
						removedLines: lines(changed.removedLines),
					};
				});
			},
		},
		file,
		grep,
		commits: async ({ excludeMerges = false } = {}) =>
			read(async (reader, captured) => {
				const commits = await readCapturedCommits(reader);
				if (commits === null) {
					return null;
				}
				const source = captured.get("commits.json");
				return commits.flatMap((item, index) => {
					if (excludeMerges && item.parents.length > 1) {
						return [];
					}
					return [at(item, source, item.author, undefined, ["commits", index, "message"])];
				});
			}),
		linkedIssues: async () =>
			read(async (reader, captured) => {
				const value = await readLinkedWorkItemCapture(reader);
				return value === null
					? null
					: {
							...value,
							items: value.items.map((item, index) =>
								at(item, captured.get("linked_work_items.json"), undefined, undefined, [
									"workItems",
									index,
									"number",
								]),
							),
						};
			}),
		reviews: async () =>
			read(async (reader, captured) => {
				const value = await readReviewThreads(reader);
				if (value === null) {
					return null;
				}
				const source = captured.get("review_threads.json");
				return {
					...value,
					/** No decision that was withdrawn or replaced earlier can be missing. */
					decisionHistoryComplete: value.decisionHistoryComplete,
					threads: value.threads.map((item, index) =>
						at(item, source, item.resolvedBy, undefined, ["threads", index, "state"]),
					),
					decisions: value.decisions.map((item, index) =>
						at(
							item,
							source,
							item.author,
							undefined,
							["reviewDecisions", index, "state"],
							item.authorId,
						),
					),
				};
			}),
		comments: async (which: "inline" | "general" | "all" = "all") =>
			read(async (reader, captured) => {
				const inline = which === "general" ? null : await readReviewComments(reader);
				const general = which === "inline" ? null : await readGeneralComments(reader);
				return {
					inline:
						inline?.map((item) =>
							at(
								item,
								captured.get("comments.json"),
								item.author,
								item.recordLine,
								undefined,
								item.authorId,
							),
						) ?? null,
					general:
						general?.map((item) =>
							at(
								item,
								captured.get("general_comments.json"),
								item.author,
								item.recordLine,
								undefined,
								item.authorId,
							),
						) ?? null,
				};
			}),
		async discussion() {
			const [discussion, reviews] = await Promise.all([pr.comments(), pr.reviews()]);
			return { discussion, reviews };
		},
		checks: async () =>
			read(async (reader, captured) => {
				const value = await readPullRequestChecks(reader);
				return value === null
					? null
					: {
							...at(value, captured.get("checks.json"), undefined, undefined, ["head_checks"]),
							head_check_runs:
								value.head_check_runs === undefined
									? undefined
									: {
											...value.head_check_runs,
											runs: value.head_check_runs.runs.map((run, index) =>
												at(run, captured.get("checks.json"), undefined, undefined, [
													"head_check_runs",
													"runs",
													index,
													"name",
												]),
											),
										},
						};
			}),
	};
	const issue = {
		get record() {
			return record(issueRecordSchema, "author", "author_id");
		},
		evidence: (field: keyof z.output<typeof issueRecordSchema>) => {
			const captured = primary();
			port.mark(captured.path);
			return quote(captured, undefined, [field]);
		},
	};
	const scan = {
		get record() {
			return record(fileRecordSchema);
		},
		file,
		grep,
	};
	const doc = {
		get record() {
			return record(documentRecordSchema, undefined, "createdByAccountId");
		},
		body: async () =>
			read(async (reader, captured) => {
				await reader.record("document.md");
				const body = captured.get("document.md");
				return body === undefined ? null : linesOf(body);
			}),
	};
	const chat = {
		get record() {
			const captured = primary();
			const value = record(threadRecordSchema);
			return {
				...value,
				messages: value.messages.map((item, index) => {
					const raw = at(
						item,
						captured,
						item.authorLogin,
						undefined,
						["messages", index, "text"],
						item.accountId,
					);
					return item.text !== null && item.text.trim() !== ""
						? {
								...raw,
								evidence: {
									path: `${captured.path}#/messages/${index}/text`,
									line: 1,
									quote: item.text,
								},
							}
						: raw;
				}),
			};
		},
	};
	const board = {
		get record() {
			return record(boardRecordSchema);
		},
		elements: async () => boardField("elements"),
		tree: async () => boardField("tree"),
		tables: async () => boardField("tables"),
		connections: async () => boardField("connections"),
		limitations: async () => boardField("limitations"),
		async linkedTo(evidence: Evidence) {
			const view = await loadBoard();
			if (view === null) {
				return null;
			}
			const { connections } = view;
			const linked = new Set<Board["elements"][number]>();
			for (const { from, to } of connections) {
				if (from.end !== "element" || to.end !== "element") {
					continue;
				}
				if (atElement(from.element, evidence)) {
					linked.add(to.element);
				}
				if (atElement(to.element, evidence)) {
					linked.add(from.element);
				}
			}
			return [...linked];
		},
		async sameSection(evidence: Evidence) {
			const view = await loadBoard();
			if (view === null) {
				return null;
			}
			const { elements } = view;
			const found = elements.find((item) => atElement(item, evidence));
			if (found === undefined) {
				return [];
			}
			const byId = new Map(elements.map((item) => [item.id, item]));
			function section(element: Board["elements"][number]) {
				let parent: Board["elements"][number] | undefined = element;
				while (parent !== undefined && parent.kind !== "section") {
					parent = byId.get(parent.parent ?? "");
				}
				return parent?.id;
			}
			const group = section(found);
			return elements.filter((item) => item !== found && section(item) === group);
		},
	};

	async function boardField<K extends keyof Board>(key: K): Promise<Board[K] | null> {
		const view = await loadBoard();
		return view === null ? null : view[key];
	}
	let loaded: Promise<Board | null> | undefined;
	const loadBoard = async () =>
		(loaded ??= read(async (reader, captured) =>
			readBoard(reader, (name) => captured.get(name)?.path ?? name),
		));

	return {
		"scm.pull_request": pr,
		"scm.pull_request_review": pr,
		"scm.issue": issue,
		"scm.file": scan,
		"docs.document": doc,
		"chat.thread": chat,
		"design.board": board,
	};
}

export type WorkViews = ReturnType<typeof viewOf>;

export function createWork(
	kind: string,
	name: string,
	people: Readonly<Record<string, string>>,
	port: WorkPort,
): Work {
	const views = viewOf(port, people);
	return {
		kind,
		name,
		as: (requested) => {
			if (kind !== requested || !Object.hasOwn(views, requested)) {
				throw new Error(`The workflow asks for ${requested}, but the work is ${kind}.`);
			}
			return views[requested];
		},
		parts: async (options = {}) => port.parts(options),
	};
}
