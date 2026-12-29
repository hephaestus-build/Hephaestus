/**
 * Readers of the captured review records. A record that was not captured returns null, distinct from
 * a captured record with no items; a read that fails throws.
 */

import { z } from "zod";

import { LEFT_OUT_MESSAGE } from "../../lib/core/left-out.ts";
import { captureFailure, commitIdSchema, type RecordReader } from "../../lib/core/record.ts";
import type { SubIssueSource } from "./issue-classification.ts";
import { pullRequestChecksRecordSchema } from "./records.ts";

export interface LinkedWorkItem {
	number: number;
	title: string;
	state?: string;
	/**
	 * `closesOnMerge` for a provider-recorded closing candidate, which may close on an eligible merge;
	 * `mentions` when only the text names it. Only `state` and `closedAt` say whether it closed.
	 */
	how?: "closesOnMerge" | "mentions";
	/** The provider's address of the issue; a closing candidate can belong to another repository. */
	url?: string;
	/** The marker, as `title` is, on a left-out issue. */
	body: string;
	createdAt?: string;
	closedAt?: string;
	subIssuesTotal?: number;
	subIssuesCompleted?: number;
	/** What the counts are of; absent when the item carries no sub-issue counts. */
	subIssuesSource?: SubIssueSource;
	/** Hephaestus may not read this issue: its title, text, address and dates are not known. */
	leftOut?: true;
}

export interface ReviewComment {
	id?: number;
	/** The `id` of the thread in `review_threads.json` this comment belongs to. */
	thread?: number;
	inReplyTo?: number;
	/** Empty on a left-out comment. */
	path: string;
	line?: number;
	/** LEFT for a line of the base, RIGHT for a line of the head. */
	side?: string;
	outdated: boolean;
	body: string;
	author?: string;
	authorId?: number;
	/** The provider classified the author as automation (an access token, an app, a service user). */
	bot: boolean;
	/** The text may be a Hephaestus copy or a quote; its authorship is not established. */
	quotesHephaestusMarker?: boolean;
	createdAt?: string;
	/** Hephaestus may not read this comment: its author, time and place in the code are not known. */
	leftOut?: true;
	/** The line of `comments.json` that holds the comment's `body`; 0 when it is not known. */
	recordLine: number;
}

export interface GeneralComment {
	body: string;
	author?: string;
	authorId?: number;
	bot: boolean;
	quotesHephaestusMarker?: boolean;
	createdAt?: string;
	/** Hephaestus may not read this comment: its author and time are not known. */
	leftOut?: true;
	/** The line of `general_comments.json` that holds the comment's `body`; 0 when it is not known. */
	recordLine: number;
}

export interface ReviewThread {
	id?: number;
	path?: string;
	line?: number;
	state: string;
	resolvedBy?: string;
	/** When the provider recorded the resolution; absent when unresolved or when only a sync saw it. */
	resolvedAt?: string;
	outdated?: boolean;
	createdAt?: string;
}

export interface ReviewDecision {
	state: string;
	author?: string;
	authorId?: number;
	bot: boolean;
	quotesHephaestusMarker?: boolean;
	submittedAt?: string;
	/** When Hephaestus read a retained decision; not the provider's submission time. */
	observedAt?: string;
	body?: string;
	dismissed?: boolean;
}

const linkedWorkItemSchema = z.object({
	number: z.int().positive(),
	title: z.string().nullable(),
	body: z.string().nullable(),
	state: z.enum(["OPEN", "CLOSED"]).optional(),
	how: z.enum(["closesOnMerge", "mentions"]).optional(),
	url: z.string().nullable().optional(),
	createdAt: z.string().optional(),
	closedAt: z.string().optional(),
	subIssuesTotal: z.int().nonnegative().optional(),
	subIssuesCompleted: z.int().nonnegative().optional(),
	subIssuesSource: z.enum(["provider", "children"]).optional(),
});
const reference = z.object({
	start: z.int().nonnegative(),
	end: z.int().positive(),
	number: z.int().positive(),
	local: z.boolean(),
	/** Index in workItems. A local target can have its words left out. */
	target: z.int().nonnegative().optional(),
});
const occurrence = z.discriminatedUnion("field", [
	reference.extend({ field: z.enum(["title", "body", "source_branch"]) }),
	reference.extend({ field: z.literal("message"), commit: commitIdSchema }),
]);

const linkedWorkItemCaptureSchema = z
	.object({
		references: z.array(occurrence).default([]),
		workItems: z.array(linkedWorkItemSchema),
		unresolvedReferences: z.array(z.int().positive()).optional(),
		otherRepositories: z
			.array(
				z.strictObject({
					reference: z
						.string()
						.max(266)
						.regex(/^[\w.-]+(?:\/[\w.-]+)+#[1-9]\d{0,9}$/u),
					closing: z.boolean(),
				}),
			)
			.max(20)
			.default([]),
		otherRepositoriesOmitted: z.int().nonnegative().default(0),
	})
	.refine(({ references, workItems }) =>
		references.every(
			({ start, end, number, local, target }) =>
				start < end && (target === undefined || (local && workItems[target]?.number === number)),
		),
	);
const commentSchema = z.object({
	body: z.string(),
	author: z.string().optional(),
	authorId: z.int().optional(),
	author_id: z.int().optional(),
	bot: z.boolean().optional(),
	quotesHephaestusMarker: z.boolean().optional(),
	createdAt: z.string().optional(),
	created_at: z.string().optional(),
	leftOut: z.literal(true).optional(),
});
// A left-out record holds the marker and nothing else. A person who writes the same sentence has an author.
const leftOutSchema = z.strictObject({ body: z.literal(LEFT_OUT_MESSAGE) });
const markLeftOut = (entry: unknown) =>
	leftOutSchema.safeParse(entry).success
		? { body: LEFT_OUT_MESSAGE, path: "", leftOut: true }
		: entry;
const reviewCommentsSchema = z.array(
	z.preprocess(
		markLeftOut,
		commentSchema.extend({
			id: z.int().nonnegative().optional(),
			thread: z.int().nonnegative().optional(),
			in_reply_to: z.int().nonnegative().optional(),
			path: z.string(),
			line: z.int().nonnegative().optional(),
			side: z.enum(["LEFT", "RIGHT"]).optional(),
			outdated: z.boolean().optional(),
		}),
	),
);
const generalCommentsSchema = z
	.object({
		comments: z.array(z.preprocess(markLeftOut, commentSchema)),
		truncated: z.boolean().optional(),
	})
	.transform((record) => {
		wholeRecord(record, "general_comments.json");
		return record.comments;
	});
const reviewThreadsSchema = z.object({
	decisionHistoryComplete: z.boolean().default(false),
	truncated: z.boolean().optional(),
	review_decision: z.string().optional(),
	threads: z.array(
		z.object({
			id: z.int().nonnegative().optional(),
			path: z.string().optional(),
			line: z.int().nonnegative().optional(),
			state: z.enum(["UNRESOLVED", "RESOLVED"]),
			resolvedBy: z.string().optional(),
			resolvedAt: z.string().optional(),
			outdated: z.boolean().optional(),
			createdAt: z.string().optional(),
		}),
	),
	reviewDecisions: z.array(
		z.object({
			state: z.enum(["APPROVED", "CHANGES_REQUESTED", "COMMENTED", "DISMISSED"]),
			author: z.string().optional(),
			authorId: z.int().optional(),
			author_id: z.int().optional(),
			bot: z.boolean().optional(),
			quotesHephaestusMarker: z.boolean().optional(),
			submittedAt: z.string().optional(),
			observedAt: z.string().optional(),
			body: z.string().optional(),
			dismissed: z.boolean().optional(),
		}),
	),
});

/** A record the provider read did not finish cannot show that something is absent, so no script reads it as if it could. */
function wholeRecord(record: { truncated?: boolean }, name: string): void {
	if (record.truncated === true) {
		throw captureFailure(`${name} does not hold the whole record`);
	}
}

async function readReviewRecord<T>(
	evidence: RecordReader,
	name: string,
	schema: z.ZodType<T>,
): Promise<{ data: T; source: string } | null> {
	const record = await evidence.record(name);
	if (record.status === "ABSENT") {
		return null;
	}
	let value: unknown;
	try {
		value = JSON.parse(record.text);
	} catch {
		throw captureFailure(`${name} is not valid JSON`);
	}
	const parsed = schema.safeParse(value);
	if (!parsed.success) {
		const issue = parsed.error.issues[0];
		throw captureFailure(
			`${name} has an invalid record shape at ${issue?.path.join(".") ?? ""}: ${issue?.message ?? "invalid"}`,
		);
	}
	return { data: parsed.data, source: record.text };
}

interface LinkedWorkItemCapture {
	references: z.output<typeof occurrence>[];
	items: LinkedWorkItem[];
	unresolved: number[];
	otherRepositories: { reference: string; closing: boolean }[];
	otherRepositoriesOmitted: number;
}

/** The linked-work-item capture; null when not captured. */
export async function readLinkedWorkItemCapture(
	evidence: RecordReader,
): Promise<LinkedWorkItemCapture | null> {
	const record = await readReviewRecord(
		evidence,
		"linked_work_items.json",
		linkedWorkItemCaptureSchema,
	);
	if (record === null) {
		return null;
	}
	return {
		references: record.data.references,
		items: record.data.workItems.map((item) => ({
			...item,
			title: item.title ?? "",
			body: item.body ?? "",
			url: item.url ?? undefined,
			// Every other item has a `url` key. A person who writes the marker as a title has one too.
			...(item.title === LEFT_OUT_MESSAGE &&
			item.body === LEFT_OUT_MESSAGE &&
			item.url === undefined
				? { leftOut: true as const }
				: {}),
		})),
		unresolved: record.data.unresolvedReferences ?? [],
		otherRepositories: record.data.otherRepositories,
		otherRepositoriesOmitted: record.data.otherRepositoriesOmitted,
	};
}

// Server records place each key on its own line. Map body lines only when they match comments one to one.
async function readCommentRecord<T>(
	evidence: RecordReader,
	name: string,
	schema: z.ZodType<T[]>,
): Promise<{ comments: T[]; bodyLines: number[] } | null> {
	const record = await readReviewRecord(evidence, name, schema);
	if (record === null) {
		return null;
	}
	const comments = record.data;
	const bodyLines = record.source
		.split("\n")
		.flatMap((line, index) => (/^\s*"body"\s*:/u.test(line) ? [index + 1] : []));
	return {
		comments,
		bodyLines: bodyLines.length === comments.length ? bodyLines : comments.map(() => 0),
	};
}

/** The inline comments, oldest first; null when `comments.json` was not captured. */
export async function readReviewComments(evidence: RecordReader): Promise<ReviewComment[] | null> {
	const record = await readCommentRecord(evidence, "comments.json", reviewCommentsSchema);
	if (record === null) {
		return null;
	}

	return record.comments.map((comment, index) => ({
		id: comment.id,
		thread: comment.thread,
		inReplyTo: comment.in_reply_to,
		path: comment.path,
		line: comment.line,
		side: comment.side,
		outdated: comment.outdated === true,
		body: comment.body,
		author: comment.author,
		...(comment.authorId === undefined && comment.author_id === undefined
			? {}
			: { authorId: comment.authorId ?? comment.author_id }),
		bot: comment.bot === true,
		...(comment.quotesHephaestusMarker === undefined
			? {}
			: { quotesHephaestusMarker: comment.quotesHephaestusMarker }),
		createdAt: comment.created_at ?? comment.createdAt,
		...(comment.leftOut === true ? { leftOut: true } : {}),
		recordLine: record.bodyLines[index] ?? 0,
	}));
}

/** The conversation comments, oldest first; null when `general_comments.json` was not captured. */
export async function readGeneralComments(
	evidence: RecordReader,
): Promise<GeneralComment[] | null> {
	const record = await readCommentRecord(evidence, "general_comments.json", generalCommentsSchema);
	if (record === null) {
		return null;
	}
	return record.comments.map((comment, index) => ({
		body: comment.body,
		author: comment.author,
		...(comment.authorId === undefined && comment.author_id === undefined
			? {}
			: { authorId: comment.authorId ?? comment.author_id }),
		bot: comment.bot === true,
		...(comment.quotesHephaestusMarker === undefined
			? {}
			: { quotesHephaestusMarker: comment.quotesHephaestusMarker }),
		createdAt: comment.createdAt ?? comment.created_at,
		...(comment.leftOut === true ? { leftOut: true } : {}),
		recordLine: record.bodyLines[index] ?? 0,
	}));
}

/** Null means review_threads.json was not captured; an empty array is a captured empty record. */
export async function readReviewThreads(evidence: RecordReader): Promise<{
	threads: ReviewThread[];
	decisions: ReviewDecision[];
	reviewDecision?: string;
	decisionHistoryComplete: boolean;
} | null> {
	const record = await readReviewRecord(evidence, "review_threads.json", reviewThreadsSchema);
	if (record !== null) {
		wholeRecord(record.data, "review_threads.json");
	}
	return record === null
		? null
		: {
				threads: record.data.threads,
				reviewDecision: record.data.review_decision,
				decisionHistoryComplete: record.data.decisionHistoryComplete,
				decisions: record.data.reviewDecisions.map((decision) => ({
					...decision,
					bot: decision.bot ?? false,
				})),
			};
}

/** Null means the checks source was not captured, never that CI was absent. */
export async function readPullRequestChecks(evidence: RecordReader) {
	const record = await readReviewRecord(evidence, "checks.json", pullRequestChecksRecordSchema);
	return record?.data ?? null;
}

interface CheckableItem {
	line: number;
	text: string;
	checked: boolean;
}

/** The task-list items (`- [ ]`, `* [x]`, `1. [ ]`) of a body, by line number. */
export function checkableItems(body: string): CheckableItem[] {
	const items: CheckableItem[] = [];
	for (const [index, line] of body.split(/\r?\n/u).entries()) {
		const match = /^\s*(?:[-*+]|\d+[.)])\s+\[(?<mark>[ xX])\]\s*(?<text>.*)$/u.exec(line);
		if (match?.groups) {
			items.push({
				line: index + 1,
				text: match.groups.text ?? "",
				checked: match.groups.mark !== " ",
			});
		}
	}
	return items;
}

/** Whether instant `a` is strictly after instant `b`; false when either is missing. */
export function later(a: string | undefined, b: string | undefined): boolean {
	return a !== undefined && b !== undefined && Date.parse(a) > Date.parse(b);
}

// Missing or invalid timestamps cannot establish event order.
export function dated(time: string | undefined): boolean {
	return !Number.isNaN(Date.parse(time ?? ""));
}
