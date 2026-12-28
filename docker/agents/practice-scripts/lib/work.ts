import { z } from "zod";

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
import { readBoard, type Board } from "../kits/team/index.ts";
import { boardRecordSchema } from "../kits/team/records.ts";
import type { Evidence } from "./result.ts";
import type { Part, Practice, Work } from "./workflow.ts";

export interface CapturedRecord {
	path: string;
	text: string;
}

export type WithEvidence<T> = T & { evidence: Evidence; mine: boolean };

export interface WorkLine {
	number: number;
	text: string;
	evidence: Evidence;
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
	"team.board": "board.json",
} as const;

export function primaryRecord(kind: string) {
	return Object.entries(recordFiles).find(([name]) => name === kind)?.[1];
}

export interface WorkPort {
	primary: CapturedRecord | null;
	diff: CapturedRecord | null;
	mark: (name: string) => void;
	record: (name: string) => Promise<CapturedRecord | null>;
	file: (path: string) => Promise<WorkFile | null>;
	grep: (pattern: string, flags: string) => Promise<WorkMatch[]>;
	parts: (options: { sources?: readonly string[]; atMost?: number }) => Promise<Part[]>;
}

function quote(record: CapturedRecord, line?: number, field?: string): Evidence {
	const lines = record.text.split("\n");
	const selected =
		field === undefined
			? line
			: lines.findIndex((text) => text.trimStart().startsWith(`${JSON.stringify(field)}:`)) + 1;
	const index =
		selected && lines[selected - 1]?.trim()
			? selected
			: lines.findIndex((text) => text.trim().length > 2) + 1;
	return { path: record.path, line: index || 1, quote: (lines[index - 1] ?? record.text).trim() };
}

function linesOf(record: CapturedRecord): WorkLine[] {
	return record.text.split("\n").map((text, index) => ({
		number: index + 1,
		text,
		evidence: { path: record.path, line: index + 1, quote: text },
	}));
}

function viewOf(port: WorkPort, about: Practice["about"]) {
	const mine = (writer: unknown) => typeof writer === "string" && writer === about?.name;
	function primary() {
		if (port.primary === null) {
			throw new Error("The record is unavailable. Declare its source and check the capture.");
		}
		return port.primary;
	}
	function record<S extends z.ZodType<object>>(
		schema: S,
		writer?: keyof z.output<S>,
	): WithEvidence<z.output<S>> {
		const captured = primary();
		const value = schema.parse(JSON.parse(captured.text));
		port.mark(captured.path);
		return {
			...value,
			evidence: quote(captured),
			mine: writer !== undefined && mine(value[writer]),
		};
	}

	// Mark a record after its reader parsed it and returned successfully.
	async function read<T>(
		run: (
			reader: {
				record: (name: string) => Promise<{ status: "ABSENT" } | { status: "FOUND"; text: string }>;
			},
			captured: Map<string, CapturedRecord>,
		) => Promise<T>,
	): Promise<T> {
		const captured = new Map<string, CapturedRecord>();
		const value = await run(
			{
				record: async (name) => {
					const found = await port.record(name);
					if (found === null) return { status: "ABSENT" };
					captured.set(name, found);
					return { status: "FOUND", text: found.text };
				},
			},
			captured,
		);
		for (const item of captured.values()) port.mark(item.path);
		return value;
	}

	function at<T>(
		value: T,
		captured: CapturedRecord | undefined,
		writer?: unknown,
		line?: number,
		field?: string,
	): WithEvidence<T> {
		if (captured === undefined) throw new Error("The record has no captured text.");
		return { ...value, evidence: quote(captured, line, field), mine: mine(writer) };
	}
	const file = port.file;
	const grep = (pattern: RegExp) => port.grep(pattern.source, pattern.flags);
	const pr = {
		get record() {
			const value = record(pullRequestRecordSchema, "author");
			return {
				...value,
				state: value.is_merged ? ("MERGED" as const) : value.state,
				mergedAt: value.merged_at,
			};
		},
		evidence: (field: keyof z.output<typeof pullRequestRecordSchema>) => {
			const captured = primary();
			port.mark(captured.path);
			return quote(captured, undefined, field);
		},
		change: {
			get files() {
				if (port.diff === null) throw new Error("The source scm.pull-request.diff is unavailable.");
				const files = parseDiff(port.diff.text);
				port.mark(port.diff.path);
				return new Map(
					[...files].map(([path, changed]) => {
						const changedLines = (lines: Map<number, string>, removed?: true) =>
							new Map(
								[...lines].map(([line, text]) => [
									line,
									{
										number: line,
										text,
										evidence: { path, line, quote: text, ...(removed ? { removed } : {}) },
									},
								]),
							);
						return [
							path,
							{
								...changed,
								addedLines: changedLines(changed.addedLines),
								removedLines: changedLines(changed.removedLines, true),
							},
						];
					}),
				);
			},
		},
		file,
		grep,
		commits: () =>
			read(
				async (reader, captured) =>
					(await readCapturedCommits(reader))?.map((item) =>
						at(item, captured.get("commits.json"), item.author, item.line),
					) ?? null,
			),
		linkedIssues: () =>
			read(async (reader, captured) => {
				const value = await readLinkedWorkItemCapture(reader);
				return value === null
					? null
					: {
							...value,
							items: value.items.map((item) =>
								at(item, captured.get("linked_work_items.json"), undefined, undefined, "number"),
							),
						};
			}),
		reviews: () =>
			read(async (reader, captured) => {
				const value = await readReviewThreads(reader);
				const source = captured.get("review_threads.json");
				return {
					...value,
					complete: value !== null,
					threads: (value?.threads ?? []).map((item) =>
						at(item, source, item.resolvedBy, undefined, "state"),
					),
					decisions: (value?.decisions ?? []).map((item) =>
						at(item, source, item.author, undefined, "state"),
					),
				};
			}),
		comments: () =>
			read(async (reader, captured) => {
				const inline = await readReviewComments(reader);
				const general = await readGeneralComments(reader);
				return {
					inline:
						inline?.map((item) =>
							at(item, captured.get("comments.json"), item.author, item.recordLine),
						) ?? null,
					general:
						general?.map((item) =>
							at(item, captured.get("general_comments.json"), item.author, item.recordLine),
						) ?? null,
				};
			}),
		checks: () =>
			read(async (reader, captured) => {
				const value = await readPullRequestChecks(reader);
				return value === null
					? null
					: at(value, captured.get("checks.json"), undefined, undefined, "head_checks");
			}),
	};
	const issue = {
		get record() {
			return record(issueRecordSchema, "author");
		},
		evidence: (field: keyof z.output<typeof issueRecordSchema>) => {
			const captured = primary();
			port.mark(captured.path);
			return quote(captured, undefined, field);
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
			return record(documentRecordSchema, "createdBy");
		},
		body: () =>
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
			const source = captured.text.split("\n");
			const textLines = source.flatMap((line, index) =>
				/^\s*"text"\s*:/u.test(line) ? [index + 1] : [],
			);
			return {
				...value,
				messages: value.messages.map((item, index) =>
					at(item, captured, item.authorLogin ?? item.authorName ?? item.author, textLines[index]),
				),
			};
		},
	};
	const board = {
		get record() {
			return record(boardRecordSchema);
		},
		elements: async () => (await loadBoard()).elements,
		tree: async () => (await loadBoard()).tree,
		tables: async () => (await loadBoard()).tables,
		connections: async () => (await loadBoard()).connections,
		limitations: async () => (await loadBoard()).limitations,
		async linkedTo(evidence: Evidence) {
			const { connections } = await loadBoard();
			return connections.filter(({ from, to }) =>
				[from, to].some((end) => end.end === "element" && atElement(end.element, evidence)),
			);
		},
		async sameSection(evidence: Evidence) {
			const { elements } = await loadBoard();
			const element = elements.find((item) => atElement(item, evidence));
			return element === undefined
				? []
				: elements.filter((item) => item.parent === element.parent && item !== element);
		},
	};
	function atElement(element: Board["elements"][number], evidence: Evidence) {
		return (
			evidence.path === element.evidence.path &&
			evidence.line !== undefined &&
			evidence.line >= element.firstLine &&
			evidence.line <= element.lastLine
		);
	}
	let loaded: Promise<Board> | undefined;
	const loadBoard = () =>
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
		"team.board": board,
	};
}

export type WorkViews = ReturnType<typeof viewOf>;

export function createWork(
	kind: string,
	name: string,
	about: Practice["about"],
	port: WorkPort,
): Work {
	const views = viewOf(port, about);
	return {
		kind,
		name,
		as: (requested) => {
			if (kind !== requested || !Object.hasOwn(views, requested)) {
				throw new Error(`The workflow asks for ${requested}, but the work is ${kind}.`);
			}
			return views[requested];
		},
		parts: (options = {}) => port.parts(options),
	};
}
