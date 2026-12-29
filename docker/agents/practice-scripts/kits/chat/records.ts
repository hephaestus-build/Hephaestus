import { z } from "zod";
import { LEFT_OUT_MESSAGE } from "../../lib/core/left-out.ts";
import { decimalIdSchema } from "../../lib/core/record.ts";

const turnSchema = z.object({
	ts: z.string(),
	author: z.string().nullable(),
	accountId: decimalIdSchema.nullable(),
	authorLogin: z.string().optional(),
	authorName: z.string().optional(),
	text: z.string().nullable(),
	edited: z.literal(true).optional(),
});

/** One turn. `leftOut` marks a turn that Hephaestus may not read. */
type ThreadMessage = z.infer<typeof turnSchema> & { leftOut?: true };

/** A turn that Hephaestus may not read. It keeps its place, and its author and time are not known. */
const leftOutTurnSchema = z
	.strictObject({ text: z.literal(LEFT_OUT_MESSAGE) })
	.transform(({ text }): ThreadMessage => ({
		ts: "",
		author: null,
		accountId: null,
		text,
		leftOut: true,
	}));

export const threadRecordSchema = z.object({
	channel: z.string(),
	threadTs: z.string(),
	messages: z.array(
		z.union([turnSchema, leftOutTurnSchema]).transform((turn): ThreadMessage => turn),
	),
	messageCount: z.int(),
	truncated: z.boolean(),
});

export const thread = { file: "conversation_thread.json", schema: threadRecordSchema };
