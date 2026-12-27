/**
 * The messages between the program host and the child process of a custom practice script. The host
 * trusts its own messages. It parses every message a child sends, because the child runs untrusted
 * code. Every request carries a call id; the host answers each once.
 */
import { z } from "zod";

import type { GrepMatch } from "../../kits/scm/grep.ts";
import type { DiffFile } from "../../kits/scm/types.ts";
import {
	REASONS,
	CANDIDATE_LIMITS,
	type Candidate,
	type Citation,
	type PracticeInputs,
} from "./contract.ts";
import type { DeclaredInputs, UnratedReason } from "./practice-script.ts";

/** The trees and the change of the reviewed work, as the host pinned them. Null without a captured tree. */
export interface JobFiles {
	head: { commit: string };
	change: { base: string; head: string; files: Map<string, DiffFile> } | null;
}

/** The immutable data of one practice's execution: the host's, never the program's. */
export interface ProgramJob {
	slug: string;
	inputs: PracticeInputs;
	files: JobFiles | null;
	now: string;
	/** Epoch milliseconds at which the practice's execution ends. */
	deadline: number;
}

export interface ChildJob extends Omit<ProgramJob, "inputs"> {
	inputs: DeclaredInputs;
	modulePath: string;
}

/** One practice that a run of a workflow package answers. The key is the host's and tells nothing about the work. */
export interface Assignment {
	readonly key: string;
	/** The key of the practice in the package. */
	readonly practice: string;
}

/** One run of a workflow package. Its process gets all of it, so it holds no id of a person, workspace or version. */
export interface WorkflowJob {
	/** The code files of the package, by their path in it. The process loads them from here, never from a folder. */
	code: Readonly<Record<string, string>>;
	kind: PracticeInputs["kind"];
	item: PracticeInputs["item"];
	files: JobFiles | null;
	assignments: readonly Assignment[];
	/** Epoch milliseconds at which the run ends. */
	deadline: number;
}

export interface ReadValues {
	read:
		| { status: "FOUND"; text: string; truncated: boolean }
		| { status: "BINARY" }
		| { status: "ABSENT" };
	list: { paths: string[]; truncated: boolean };
	grep: { matches: GrepMatch[]; truncated: boolean };
	record: { status: "FOUND"; text: string } | { status: "ABSENT" };
	cite: Citation;
}
export type ReadValue = ReadValues[keyof ReadValues];

/** Why the host stopped the program: its deadline, the attempt's budget, or a cancellation. */
export type AbortReason = "deadline" | "budget" | "cancelled";

export type HostMessage =
	| { kind: "job"; job: ChildJob }
	| { kind: "meta-accepted" }
	| { kind: "exit" }
	| { kind: "read-result"; id: number; value: ReadValue }
	| { kind: "read-failed"; id: number; reason: UnratedReason; message: string }
	| { kind: "review-failed"; id: number; reason: UnratedReason; message: string }
	| { kind: "abort"; reason: AbortReason }
	| { kind: "workflow"; job: WorkflowJob }
	/** The read step is open: the program can read the work. */
	| { kind: "step-ready"; id: number }
	| { kind: "step-done"; id: number; value?: Candidate }
	| { kind: "step-failed"; id: number; reason: UnratedReason; message: string };

/** The longest log line a child may send. */
export const MAX_LOG_CHARS = 2000;
export const MAX_IPC_MESSAGE_BYTES = 524_288;

const callId = z.int().nonnegative().max(Number.MAX_SAFE_INTEGER);
const lineNumber = z.int().min(1).max(2_147_483_647);
const shortText = z.string().min(1).max(CANDIDATE_LIMITS.pathChars);

const readRequestSchema = z.union([
	z.strictObject({
		op: z.literal("read"),
		path: shortText,
		offsetLine: lineNumber.optional(),
		maxLines: lineNumber.optional(),
	}),
	z.strictObject({ op: z.literal("list"), glob: shortText.optional() }),
	z.strictObject({
		op: z.literal("grep"),
		pattern: shortText,
		glob: shortText.optional(),
		maxResults: z.int().positive().max(1000).optional(),
		fixedString: z.boolean().optional(),
	}),
	z.strictObject({ op: z.literal("record"), name: shortText }),
	z.strictObject({
		op: z.literal("cite"),
		source: z.literal("tree"),
		path: shortText,
		startLine: lineNumber,
		endLine: lineNumber.optional(),
	}),
	z.strictObject({
		op: z.literal("cite"),
		source: z.literal("change"),
		path: shortText,
		side: z.enum(["OLD", "NEW"]),
		startLine: lineNumber,
		endLine: lineNumber.optional(),
	}),
	z.strictObject({
		op: z.literal("cite"),
		source: z.literal("record"),
		name: shortText,
		startLine: lineNumber,
		endLine: lineNumber.optional(),
	}),
]);

/** A governed read of the reviewed work, answered from its pinned captures. */
export type ReadRequest = z.infer<typeof readRequestSchema>;

export const childMessageSchema = z.discriminatedUnion("kind", [
	z.strictObject({ kind: z.literal("meta"), meta: z.unknown() }),
	z.strictObject({ kind: z.literal("read"), id: callId, request: readRequestSchema }),
	/** The options are parsed with the review input's own schema when the host answers the request. */
	z.strictObject({
		kind: z.literal("review"),
		id: callId,
		options: z.unknown(),
		captureFailures: z.array(z.string()).optional(),
	}),
	z.strictObject({ kind: z.literal("log"), text: z.string().max(MAX_LOG_CHARS) }),
	z.strictObject({
		kind: z.literal("result"),
		value: z.unknown(),
		captureFailures: z.array(z.string()).optional(),
	}),
	z.strictObject({
		kind: z.literal("failed"),
		message: z.string(),
		reason: z.enum([...REASONS, "cancelled"]).optional(),
	}),
]);
export type ChildMessage = z.infer<typeof childMessageSchema>;

const stepName = z.string().min(1).max(64);
const assignmentKey = z.string().min(1).max(64);
const failureReason = z.enum([...REASONS, "cancelled"]);

export const workflowMessageSchema = z.discriminatedUnion("kind", [
	/** The package is loaded, and its program starts. */
	z.strictObject({ kind: z.literal("started") }),
	z.strictObject({ kind: z.literal("read-step"), id: callId, step: stepName }),
	z.strictObject({ kind: z.literal("read"), id: callId, request: readRequestSchema }),
	z.strictObject({
		kind: z.literal("read-done"),
		id: callId,
		failure: z.strictObject({ reason: failureReason, message: z.string() }).optional(),
	}),
	/** The options are parsed with the review input's own schema when the host answers the request. */
	z.strictObject({
		kind: z.literal("review"),
		id: callId,
		step: stepName,
		key: assignmentKey,
		options: z.unknown(),
	}),
	z.strictObject({ kind: z.literal("each"), id: callId, key: assignmentKey }),
	z.strictObject({ kind: z.literal("each-done"), id: callId, error: z.string().optional() }),
	z.strictObject({ kind: z.literal("answer"), key: z.string(), value: z.unknown().optional() }),
	z.strictObject({ kind: z.literal("log"), text: z.string().max(MAX_LOG_CHARS) }),
	z.strictObject({ kind: z.literal("result") }),
	z.strictObject({
		kind: z.literal("failed"),
		message: z.string(),
		reason: failureReason.optional(),
	}),
]);
export type WorkflowMessage = z.infer<typeof workflowMessageSchema>;

/** The JSON value of a message as it came from a program's process, or why the host does not read it. */
export function messageValue(raw: unknown): { value: unknown } | { error: string } {
	if (typeof raw !== "string") {
		return { error: "the program's process must send JSON text" };
	}
	if (Buffer.byteLength(raw) > MAX_IPC_MESSAGE_BYTES) {
		return { error: `the program sent a message larger than ${MAX_IPC_MESSAGE_BYTES} bytes` };
	}
	try {
		return { value: JSON.parse(raw) };
	} catch {
		return { error: "the program sent a message that is not JSON" };
	}
}
