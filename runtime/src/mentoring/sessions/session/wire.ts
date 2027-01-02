import { z } from "zod";
import type { Address } from "#src/mentoring/sessions/together/forms.ts";
import { cause, id } from "#src/platform/runtime/schema.ts";
import type { Envelope } from "#src/reviews/workflows/contract/session.ts";

const positive = z.int().positive();
const at = z.iso.datetime();
// A person's words have no fixed length. The wire bounds one request, not one message.
const text = z
	.string()
	.min(1)
	.refine((value) => value.trim().length > 0 && !value.includes("\0"));
export const person = z.string().regex(/^[1-9]\d{0,18}$/u);
export const address = z.custom<Address>(
	(value) =>
		typeof value === "string" &&
		(/^personal:[1-9]\d{0,18}\/[1-9]\d{0,18}$/u.test(value) ||
			/^shared:[^\p{Cc}\s]{1,200}$/u.test(value)),
);
export const owner = z.strictObject({ kind: z.literal("session"), address });
const ref = z.strictObject({ kind: id, id });
const surface = z.discriminatedUnion("kind", [
	z.strictObject({ kind: z.literal("app") }),
	z.strictObject({ kind: z.literal("tool"), place: z.uuid(), conversation: z.uuid() }),
]);
const subject = z.strictObject({ item: id, part: ref.optional(), revision: id.optional() });
const message = z.strictObject({
	conversation: id,
	surface,
	sender: person,
	nativeId: id,
	revision: id,
	at,
	replyTo: id.optional(),
	about: subject.optional(),
	unreadFile: z.literal(true).optional(),
	text,
	attachments: z.array(z.strictObject({ id, digest: id })),
});
export const delivery = z.union([
	z.strictObject({ state: z.literal("confirmed"), nativeId: id }),
	z.strictObject({ state: z.enum(["pending", "uncertain", "refused", "failed"]), reason: id }),
]);
export const envelope = z
	.strictObject({
		to: address,
		at,
		cause,
		body: z.discriminatedUnion("kind", [
			z.strictObject({ kind: z.literal("said"), message }),
			z.strictObject({
				kind: z.literal("edited"),
				surface: surface.options[1],
				nativeId: id,
				revision: id,
				text: text.nullable(),
			}),
			z.strictObject({ kind: z.literal("stop"), conversation: id, turn: id }),
			z.strictObject({
				kind: z.literal("conversation"),
				id,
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
				expectedRevision: positive.nullable(),
				text: text.nullable(),
			}),
			z.discriminatedUnion("effect", [
				z.strictObject({ kind: z.literal("wake"), cause: id, effect: z.literal("WAKE") }),
				z.strictObject({
					kind: z.literal("wake"),
					cause: id,
					item: id,
					seen: positive,
					effect: z.enum(["NOTE", "TURN", "REVIEW", "RECHECK", "CLARIFY"]),
					version: id.optional(),
					message: id.optional(),
					messagePartType: id.optional(),
					messagePartKey: id.optional(),
					messageVersion: id.optional(),
					thread: id.optional(),
					removed: z.literal(true).optional(),
					onItem: z.literal(true).optional(),
					parent: id.optional(),
					findings: z.array(z.strictObject({ check: id, finding: id, version: id })),
				}),
			]),
			z.strictObject({
				kind: z.literal("receipt"),
				key: id,
				state: z.enum(["confirmed", "pending", "uncertain", "refused", "failed"]),
			}),
			z.strictObject({ kind: z.literal("erase"), subject: id }),
			z.strictObject({ kind: z.literal("rename"), subject: id, now: id }),
			z.strictObject({ kind: z.literal("forget"), connection: id }),
			z.strictObject({ kind: z.literal("unsaid"), surface: surface.options[1], nativeId: id }),
			z.strictObject({ kind: z.literal("deleted"), conversation: id, message: id.optional() }),
			z.strictObject({
				kind: z.literal("uncopy"),
				from: at,
				to: at,
				items: z.array(id).min(1).optional(),
			}),
		]),
	})
	.refine(
		({ to, cause: origin, body }) =>
			body.kind !== "wake" ||
			(body.cause === origin.root &&
				origin.source === "event" &&
				// A place can hold any of its items. Java knows which.
				(body.effect === "WAKE" || to === `shared:${body.item}` || /^shared:[1-9]\d*\//u.test(to))),
	) satisfies z.ZodType<Envelope>;
export const history = z.union([
	z.strictObject({
		op: z.literal("search"),
		query: z.string().max(512),
		conversations: z.array(id).optional(),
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
			section: z.literal("entries"),
			ids: z.array(z.uuid()).min(1).max(50),
		}),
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
		// Whether a turn still waits for the answer to this call. After an `uncopy` none does.
		z.strictObject({ op: z.literal("waits"), call: id }),
		z.strictObject({
			op: z.enum(["activity", "notes", "conversations"]),
			after: z.int().nonnegative(),
		}),
	]),
});
export const stream = z.strictObject({ owner, conversation: id, after: z.int().nonnegative() });
export const control = z.strictObject({
	owner,
	generation: z.literal(1),
	op: z.enum(["stop", "status", "close", "open", "resume", "erase", "export"]),
	cursor: id.optional(),
});
export type Inspection = z.infer<typeof inspect>["query"];
// One person had two accounts. The personal session of the one that stays takes the other's conversations.
export const absorption = z.strictObject({
	owner,
	generation: z.literal(1),
	op: z.literal("absorb"),
	source: person,
});
