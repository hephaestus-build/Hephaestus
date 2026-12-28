import { z } from "zod";

import type { Failure } from "../../host/contract.ts";
import type { Evidence } from "../result.ts";
import type { CapturedRecord } from "../work.ts";
import type { Json, Practice } from "../workflow.ts";

export const MAX_LOG_CHARS = 2000;
export const MAX_IPC_MESSAGE_BYTES = 524_288;
export const json = z.json();

const id = z.int().nonnegative();
const text = z.string().min(1);
const title = text.max(200);
const failure = z.strictObject({
	reason: z.enum([
		"NOT_CAPTURED",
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
		prompt: text,
		label: title.optional(),
		phase: title.optional(),
		model: z.enum(["quick", "strong"]).optional(),
		effort: z.enum(["low", "medium", "high"]).optional(),
		parts: z.array(text).max(1000),
		data: json.optional(),
		schema: json.optional(),
		result: z.boolean(),
		tools: z.boolean(),
	}),
	z.strictObject({
		op: z.literal("workflow"),
		name: text.max(100),
		phase: title.optional(),
		args: json.optional(),
	}),
	z.strictObject({ op: z.literal("record"), name: text.max(4096) }),
	z.strictObject({ op: z.literal("file"), path: text.max(4096) }),
	z.strictObject({
		op: z.literal("grep"),
		pattern: text.max(4096),
		flags: z.string().regex(/^[dgimsuvy]*$/u),
	}),
	z.strictObject({
		op: z.literal("parts"),
		sources: z.array(text).optional(),
		atMost: z.int().nonnegative().optional(),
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
	description: z.string().optional(),
	phases: z.array(z.object({ title, detail: z.string().optional() })).max(100),
	models: z
		.array(z.enum(["quick", "strong"]))
		.max(2)
		.optional(),
});
const answerCheck = z.strictObject({
	malformed: z.string().optional(),
	refused: z.string().optional(),
});
export type AnswerCheck = z.infer<typeof answerCheck>;

export const workflowMessageSchema = z.discriminatedUnion("kind", [
	z.strictObject({ kind: z.literal("started"), meta: metaSchema }),
	z.strictObject({ kind: z.literal("request"), id, request, at: z.string().optional() }),
	z.strictObject({ kind: z.literal("check"), id, check: answerCheck }),
	z.strictObject({ kind: z.literal("mark"), path: text }),
	z.strictObject({ kind: z.literal("phase"), title }),
	z.strictObject({ kind: z.literal("log"), text: z.string().max(MAX_LOG_CHARS) }),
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
	about: Practice["about"];
	budget: number | null;
	spent: number;
	primary: CapturedRecord | null;
	item: Json;
	itemEvidence?: Evidence;
	diff: CapturedRecord | null;
}

export type HostMessage =
	| { kind: "workflow"; job: WorkflowJob }
	| { kind: "exit" }
	| { kind: "reply"; id: number; value: unknown; spent: number }
	| { kind: "rejected"; id: number; failure: Failure }
	| { kind: "check"; id: number; request: number; value: Json };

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
