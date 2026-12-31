import { z } from "zod";
import type { Envelope } from "#src/contract/session.ts";
import { self, type Journal } from "#src/session/journal.ts";
import type { Posted, State } from "#src/session/timeline.ts";
import { owner } from "#src/session/wire.ts";
import { sha } from "#src/transport.ts";

import type { Receipt } from "./absorb.ts";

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
interface Progress {
	count: number;
	digest: string;
	closed: boolean;
}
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
function rememberSlackQuestion(kv: SyncKvStorage, row: Entry) {
	// The public entry keeps its UUID. Only the DM that the transfer names can revise this question. For an early
	// question that recorded none, the transfer names the DM of the main conversation.
	const place = slackPlace(row);
	if (place !== null) {
		kv.put(`slack:${row.id}`, place);
	}
}
function restoreMessage(
	kv: SyncKvStorage,
	row: Extract<RecordRow, { type: "entry" }>,
	id: string,
	position: number,
) {
	const { words, payload, ...metadata } = row;
	const message = {
		id: row.id,
		imported: true,
		turnId: row.turn ?? undefined,
		surface: { kind: "app" },
		edited: row.edited ?? undefined,
		request: row.surface === "APP" ? (row.request ?? undefined) : undefined,
		position,
		conversation: id,
		sender: row.kind === "ANSWER" ? self : row.person,
		nativeId: row.id,
		revision: row.revision,
		at: row.at,
		text: row.redacted === null ? words : "",
		attachments: [],
		vote:
			row.vote === null ? undefined : ({ HELPFUL: "up", NOT_HELPFUL: "down" } as const)[row.vote],
		deleted: Boolean(row.redacted),
	} satisfies Posted;
	kv.put(`message:${String(position).padStart(16, "0")}`, message);
	kv.put(`basis:${row.id}`, { ...metadata, payload: row.redacted === null ? payload : null });
	rememberSlackQuestion(kv, row);
}
// Where the answer to an accepted input is kept, by the key that Java sent it with.
export async function receiptKey(key: string) {
	return `cause:${await sha(key)}`;
}
// The old submission key bound the question to the same words and conversation.
// After erasure only the key remains. It must still prevent a second dispatch.
export function repeatedQuestion(journal: Journal, turn: string, { body }: Envelope) {
	if (body.kind !== "said") {
		return false;
	}
	const original = journal
		.rows<Posted>("message:")
		.find((m) => m.turnId === turn && m.sender !== self);
	return (
		original !== undefined &&
		original.deleted !== true &&
		original.text === body.message.text &&
		original.sender === body.message.sender &&
		(body.message.surface.kind === "tool" || original.conversation === body.message.conversation)
	);
}

function restoreTurn(
	kv: SyncKvStorage,
	journal: Journal,
	row: Extract<RecordRow, { type: "turn" }>,
	id: string,
	position: number,
	key: string | undefined,
) {
	if (key !== undefined) {
		kv.put(key, { importedTurn: row.id, position } satisfies Receipt);
	}
	if (row.surface === "APP") {
		kv.put(`status:${row.id}`, {
			id: row.id,
			conversation: id,
			requestId: row.request,
			createdAt: row.at,
			status: row.status,
			surface: row.surface,
			attempt: row.details.attempt,
			// The source allowed a second attempt after a lost holder.
			maxAttempts: 2,
			change: position,
			finishedAt: row.finished ?? undefined,
			error: row.error ?? undefined,
			read: [],
			missing: [],
		} satisfies State);
	}
	journal.record(
		{ source: "version", id: row.id, at: row.at },
		row.status === "DONE"
			? { kind: "act", act: "said", conversation: id, turn: row.id, message: row.id }
			: {
					kind: "act",
					act: row.status === "STOPPED" ? "stopped" : "failed",
					conversation: id,
					turn: row.id,
					reason: row.error ?? row.status,
				},
		row.at,
	);
}
export async function restore(
	storage: DurableObjectStorage,
	journal: Journal,
	workspace: string,
	request: z.infer<typeof transfer>,
) {
	const { row, ordinal, previous } = request;
	const { kv } = storage;
	if (
		kv.get<boolean>("revoked") === true ||
		(row && request.owner.address !== `mentor:${row.workspace}/${row.person}`) ||
		(row && row.workspace !== workspace)
	) {
		throw new Error("Wrong owner");
	}
	const progress = kv.get<Progress>("import") ?? { count: 0, digest: "", closed: false };
	const digest = row ? await checksum(previous, row) : previous;
	if (ordinal < progress.count) {
		if (kv.get(`import:${ordinal}`) !== digest) {
			throw new Error("History changed");
		}
		return { count: ordinal + 1, digest };
	}
	if (
		progress.count !== ordinal ||
		previous !== progress.digest ||
		(progress.closed && row) ||
		(!progress.count && journal.position)
	) {
		throw new Error("Out of order");
	}
	if (!row) {
		kv.put("import", { ...progress, closed: true });
		return progress;
	}
	const key =
		row.type === "turn" && row.surface !== "SYSTEM" ? await receiptKey(row.request) : undefined;
	return storage.transactionSync(() => {
		const position = journal.next();
		const roomKey = `original:${row.type === "room" ? row.id : row.conversation}`;
		if (row.type === "room") {
			const id = row.parent !== null && row.fork !== null ? `thread:${row.fork}` : "main";
			if (journal.room(id)) {
				throw new Error("Duplicate room");
			}
			journal.timeline.open(id, row.id);
			journal.open(id);
			if (row.parent === null) {
				kv.put("epoch", Number(row.epoch));
			} else {
				kv.put(`parent:${id}`, "main");
			}
			kv.put(`metadata:${id}`, row);
			if (row.read !== null) {
				kv.put(`read:${id}`, row.read);
			}
		} else if (row.type !== "entry" || !row.cleared) {
			const id = kv.get<string>(roomKey);
			if (id === undefined) {
				throw new Error("Missing room");
			}
			if (row.type === "entry" && (row.kind === "USER" || row.kind === "ANSWER")) {
				restoreMessage(kv, row, id, position);
			} else {
				kv.put(`archive:${id}:${row.id}`, row);
				if (row.type === "turn") {
					restoreTurn(kv, journal, row, id, position, key);
				}
			}
		}
		const saved = { count: ordinal + 1, digest, closed: false };
		kv.put(`import:${ordinal}`, digest);
		kv.put("import", saved);
		return saved;
	});
}
