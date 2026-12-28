import { z } from "zod";

import type { Failure } from "../../host/contract.ts";
import type { Evidence } from "../result.ts";
import type { CapturedRecord, ChangePath } from "../work.ts";
import { SOURCES, type Json, type Practice } from "../workflow.ts";

export const MAX_LOG_CHARS = 2000;
export const MAX_IPC_MESSAGE_BYTES = 524_288;
export const json = z.json();

const id = z.int().nonnegative();
const text = z.string().min(1);
const title = text.max(200);
const failure = z.strictObject({
	reason: z.enum([
		"NOT_CAPTURED",
		"NOT_READ",
		"NO_ACCESS",
		"MODEL_FAILED",
		"TIME",
		"BUDGET",
		"LIMIT",
		"WORKFLOW_FAILED",
	]),
	message: z.string(),
	at: z.string().optional(),
});

const request = z.discriminatedUnion("op", [
	z.strictObject({
		op: z.literal("agent"),
		decides: z.literal(true).optional(),
		prompt: text,
		label: title.optional(),
		phase: title.max(128).optional(),
		model: z.enum(["quick", "strong"]).optional(),
		effort: z.enum(["low", "medium", "high"]).optional(),
		parts: z.array(text).max(1000),
		data: json.optional(),
		schema: json.optional(),
		tools: z.boolean(),
	}),
	z.strictObject({
		op: z.literal("workflow"),
		name: text.max(100),
		phase: title.max(128).optional(),
		label: title.optional(),
		args: json.optional(),
	}),
	z.strictObject({
		op: z.literal("review"),
		practice: text,
		phase: title.max(128).optional(),
		label: title.optional(),
	}),
	z.strictObject({
		op: z.literal("workflow-end"),
		session: text,
		result: json.optional(),
		failure: failure.optional(),
	}),
	z.strictObject({ op: z.literal("paths"), sources: z.array(z.enum(SOURCES)).optional() }),
	z.strictObject({ op: z.literal("record"), name: text.max(4096) }),
	z.strictObject({ op: z.literal("file"), path: text.max(4096) }),
	z.strictObject({
		op: z.literal("grep"),
		pattern: text.max(4096),
		flags: z.string().regex(/^[dgimsuvy]*$/u),
	}),
	z.strictObject({
		op: z.literal("parts"),
		sources: z.array(z.enum(SOURCES)).optional(),
		files: z.array(text).optional(),
	}),
	z.strictObject({
		op: z.literal("save"),
		practice: text,
		result: json.optional(),
		failure: failure.optional(),
	}),
]);
export type Request = z.infer<typeof request>;
export type AgentRequest = Extract<Request, { op: "agent" }>;

export const metaSchema = z.object({
	name: title,
	phases: z.array(z.object({ title: title.max(128), detail: z.string().optional() })).max(100),
	models: z.tuple([]).optional(),
});
const answerCheck = z.strictObject({
	malformed: z.string().optional(),
	refused: z.string().optional(),
});
export type AnswerCheck = z.infer<typeof answerCheck>;

export const workflowMessageSchema = z.discriminatedUnion("kind", [
	z.strictObject({ kind: z.literal("started"), meta: metaSchema }),
	z.strictObject({
		kind: z.literal("request"),
		id,
		request,
		at: z.string().optional(),
		session: text.optional(),
		branch: z
			.string()
			.max(255)
			.regex(/^\d+\.\d+(?:\/\d+\.\d+)*$/u)
			.optional(),
		meta: metaSchema.optional(),
	}),
	z.strictObject({ kind: z.literal("check"), id, check: answerCheck }),
	z.strictObject({ kind: z.literal("mark"), path: text }),
	z.strictObject({ kind: z.literal("change-read"), paths: z.array(text) }),
	z.strictObject({ kind: z.literal("change-listed") }),
	z.strictObject({
		kind: z.literal("log"),
		text: z.string().max(MAX_LOG_CHARS),
		session: text.optional(),
	}),
	z.strictObject({ kind: z.literal("result"), value: json }),
	z.strictObject({ kind: z.literal("failed"), failure }),
]);
export type WorkflowMessage = z.infer<typeof workflowMessageSchema>;

export interface WorkflowJob {
	code: Readonly<Record<string, string>>;
	file: string;
	args: Json;
	root: boolean;
	kind: string;
	name: string;
	person: Practice["person"];
	identities: readonly string[];
	practice?: Practice;
	run?: boolean;
	budget: number | null;
	dataBytes: number;
	primary: CapturedRecord | null;
	item: Json;
	itemEvidence?: Evidence;
	diff: CapturedRecord | null;
	listedPaths?: readonly ChangePath[];
}

export type HostMessage =
	| { kind: "workflow"; job: WorkflowJob }
	| { kind: "exit" }
	| { kind: "reply"; id: number; value: unknown }
	| { kind: "rejected"; id: number; failure: Failure }
	| { kind: "check"; id: number; request: number; value: Json; normalized: boolean };

export function messageValue(raw: unknown): { value: unknown } | { error: string } {
	if (typeof raw !== "string") {
		return { error: "The workflow must send JSON text." };
	}
	if (Buffer.byteLength(raw) > MAX_IPC_MESSAGE_BYTES) {
		return { error: `The workflow sent a message larger than ${MAX_IPC_MESSAGE_BYTES} bytes.` };
	}
	try {
		const value: unknown = JSON.parse(raw);
		return { value };
	} catch {
		return { error: "The workflow sent a message that is not JSON." };
	}
}
