import { z } from "zod";
import { owner } from "#src/session/wire.ts";
import { sha } from "#src/transport.ts";

const uuid = z.uuid();
const text = z.string().nullable();
const source = z.strictObject({
	workspace: z.string(),
	person: z.string(),
	id: uuid,
	at: z.string(),
});
const stored = source.extend({
	conversation: uuid,
	surface: z.enum(["APP", "SLACK", "SYSTEM"]),
	request: text,
	basis: uuid.nullable(),
});
export const record = z.discriminatedUnion("type", [
	source.extend({
		type: z.literal("room"),
		parent: uuid.nullable(),
		fork: uuid.nullable(),
		epoch: z.string(),
		read: text,
		cleared: text,
		active: z.string(),
		team: text,
		user: text,
		channel: text,
	}),
	stored.extend({
		type: z.literal("turn"),
		status: z.enum(["DONE", "FAILED", "STOPPED"]),
		run: uuid,
		started: text,
		finished: text,
		error: text,
		request: z.string(),
		details: z.looseObject({ attempt: z.int().nonnegative() }),
	}),
	stored
		.extend({
			type: z.literal("entry"),
			kind: z.enum(["USER", "ANSWER", "TOOL_RESULT", "SYSTEM", "SUMMARY", "DIGEST"]),
			seq: z.string(),
			revision: z.string(),
			edited: text,
			redacted: text,
			cleared: z.boolean(),
			vote: z.enum(["HELPFUL", "NOT_HELPFUL"]).nullable(),
			turn: uuid.nullable(),
			native: text,
			channel: text,
			team: text,
			words: z.string(),
			payload: z.json(),
		})
		.refine((row) => !row.cleared || row.redacted !== null),
]);
export type RecordRow = z.infer<typeof record>;
export const transfer = z.strictObject({
	owner,
	generation: z.literal(1),
	op: z.literal("import"),
	ordinal: z.int().nonnegative(),
	row: record.nullable(),
	previous: z.string(),
});
export const checksum = async (previous: string, row: RecordRow) =>
	sha(JSON.stringify([previous, row]));
type Entry = Extract<RecordRow, { type: "entry" }>;
// A question that a person wrote in Slack and that is still there.
export const slackQuestion = (row: Entry) =>
	row.kind === "USER" &&
	row.surface === "SLACK" &&
	row.redacted === null &&
	row.native !== null &&
	row.native !== "";
// Where Slack holds the question, or nothing when no direct message is recorded for it. Without it, an edit or a
// deletion in Slack does not find the question. Its words can be gone by their age already, and its answer is
// still here.
export function slackPlace(row: Entry) {
	const { native, team, channel } = row;
	if (
		row.kind !== "USER" ||
		row.surface !== "SLACK" ||
		native === null ||
		native === "" ||
		team === null ||
		team === "" ||
		channel === null ||
		!channel.startsWith("D")
	) {
		return null;
	}
	return `dm:${team}:${channel}:${native}`;
}
