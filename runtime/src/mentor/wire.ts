import { z } from "zod";
import type { Runtime } from "#src/contract/boundary.ts";
import { id, pin } from "#src/schema.ts";

const positive = z.int().positive();
const at = z.iso.datetime();
const text = z
	.string()
	.min(1)
	.max(16_384)
	.refine((value) => value.trim().length > 0 && !value.includes("\0"));
export const person = z.string().regex(/^[1-9]\d{0,18}$/u);
const owner = z.strictObject({ kind: z.literal("mentor"), person });
const cause = z.strictObject({ source: id, id, at });
const app = z.strictObject({ kind: z.literal("app"), id });
const route = z.discriminatedUnion("kind", [
	app,
	z.strictObject({ kind: z.literal("dm"), id, connection: id, channel: id }),
	z.strictObject({ kind: z.literal("shared"), id, connection: id, channel: id, thread: id }),
]);
const message = z.strictObject({
	conversation: route,
	sender: person,
	nativeId: id,
	revision: id,
	at,
	replyTo: id.optional(),
	pageContext: z.string().max(500).optional(),
	text,
	attachments: z.array(z.strictObject({ id, digest: id })).max(32),
});
const task = z.strictObject({ task: id, generation: positive });
const automation = z.strictObject({
	id,
	version: positive,
	instruction: text,
	conversation: id,
	trigger: z.union([
		z.strictObject({
			at,
			repeat: z
				.strictObject({
					rule: z.enum(["daily", "weekly"]),
					zone: id.refine((zone) => {
						try {
							Intl.DateTimeFormat("en", { timeZone: zone });
							return true;
						} catch {
							return false;
						}
					}),
				})
				.optional(),
		}),
		z.strictObject({ work: person, event: z.enum(["revision", "checks", "reply"]) }),
	]),
	stop: z.union([
		z.strictObject({ kind: z.enum(["once", "untilCanceled"]) }),
		z.strictObject({ kind: z.literal("until"), at }),
	]),
	state: z.enum(["enabled", "paused", "canceled"]),
});
export const delivery = z.union([
	z.strictObject({ state: z.literal("confirmed"), nativeId: id }),
	z.strictObject({ state: z.enum(["pending", "uncertain", "refused", "failed"]), reason: id }),
]);
export const notice = z.strictObject({
	to: owner,
	cause,
	event: z.discriminatedUnion("kind", [
		z.strictObject({ kind: z.literal("result"), review: id, result: id }),
		z.strictObject({ kind: z.literal("message"), message }),
		z.strictObject({
			kind: z.enum(["correct", "stop"]),
			message,
			target: z.union([task, z.strictObject({ turn: id })]),
		}),
		z.strictObject({
			kind: z.literal("startTask"),
			instruction: task.extend({
				source: id,
				revision: id,
				latestInstruction: z.strictObject({ message: id, text }),
				cause,
				conversation: id,
			}),
		}),
		z.strictObject({
			kind: z.literal("conversation"),
			conversation: app,
			op: z.enum(["open", "archive", "reopen", "erase"]),
		}),
		z.strictObject({
			kind: z.literal("mark"),
			conversation: id,
			message: id,
			op: z.enum(["read", "up", "down", "clearVote", "erase"]),
		}),
		z.strictObject({
			kind: z.literal("note"),
			id,
			expectedRevision: id.nullable(),
			text: text.nullable(),
		}),
		z.strictObject({
			kind: z.literal("editAutomation"),
			expectedVersion: positive.nullable(),
			value: automation,
		}),
		z.strictObject({ kind: z.enum(["revision", "checks", "reply"]), pin, thread: id.optional() }),
		z.strictObject({ kind: z.literal("plan"), version: id, occurrence: id }),
		z.strictObject({ kind: z.literal("reaction"), copy: id, actor: id, reaction: id }),
		z.strictObject({ kind: z.literal("delivery"), copy: id, status: delivery }),
	]),
}) satisfies z.ZodType<Runtime["event"]["request"]>;
export const history = z.union([
	z.strictObject({
		op: z.literal("search"),
		query: z.string().max(512),
		conversations: z.array(id).max(64).optional(),
		from: at.optional(),
		to: at.optional(),
		cursor: z
			.string()
			.regex(/^\d{1,15}$/u)
			.optional(),
	}),
	z.strictObject({
		op: z.literal("messages"),
		conversation: id,
		message: id,
		before: z.int().min(0).max(50),
		after: z.int().min(0).max(50),
	}),
]);
export const inspect = z.strictObject({
	owner,
	query: z.union([
		z.strictObject({
			op: z.literal("timeline"),
			section: z.enum(["snapshot", "changes", "page", "entry", "thread", "turn", "submission"]),
			conversation: id.optional(),
			id: z.uuid().optional(),
			size: z.int().min(1).max(100).optional(),
			before: z.int().positive().optional(),
			after: z.int().nonnegative().optional(),
		}),
		history,
		z.strictObject({
			op: z.literal("entries"),
			conversation: id,
			size: z.int().min(1).max(100),
			cursor: z
				.string()
				.regex(/^\d{1,15}$/u)
				.optional(),
		}),
		z.strictObject({ op: z.literal("room"), conversation: id }),
		z.strictObject({
			op: z.enum(["activity", "notes", "conversations", "automations"]),
			after: z.int().nonnegative(),
		}),
	]),
});
export const stream = z.strictObject({ owner, conversation: id, after: z.int().nonnegative() });
export const control = z.strictObject({
	owner,
	generation: z.literal(1),
	op: z.enum(["stop", "status", "revoke", "erase", "export"]),
	cursor: id.optional(),
});
export type Notice = z.infer<typeof notice>;
export interface Entry {
	workspace: string;
	audience: "PERSONAL" | "BOARD";
	generation: 1;
	body: Notice;
}
export type Inspection = z.infer<typeof inspect>["query"];
export const absorption = z.strictObject({
	owner,
	generation: z.literal(1),
	op: z.literal("absorb"),
	source: person,
});
