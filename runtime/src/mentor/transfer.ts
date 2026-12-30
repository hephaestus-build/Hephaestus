import { z } from "zod";
import { sha } from "#src/transport.ts";
import type { Receipt } from "./absorb.ts";
import type { Journal } from "./journal.ts";
import type { Posted, State } from "./timeline.ts";
import type { Notice } from "./wire.ts";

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
	owner: z.strictObject({ kind: z.literal("mentor"), person: z.string() }),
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
function rememberSlackQuestion(kv: SyncKvStorage, row: Extract<RecordRow, { type: "entry" }>) {
	// The public entry keeps its UUID. Only the recorded DM can revise this
	// question. A later connection on the main conversation proves nothing.
	if (
		row.kind === "USER" &&
		row.surface === "SLACK" &&
		row.redacted === null &&
		row.team !== null &&
		row.team !== "" &&
		row.channel?.startsWith("D") === true &&
		row.native !== null &&
		row.native !== ""
	) {
		kv.put(`slack:${row.id}`, `dm:${row.team}:${row.channel}:${row.native}`);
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
		surface: row.surface,
		edited: row.edited ?? undefined,
		request: row.surface === "APP" ? (row.request ?? undefined) : undefined,
		position,
		conversation: { kind: "app", id },
		sender: row.kind === "ANSWER" ? "mentor" : row.person,
		nativeId: row.id,
		revision: row.revision,
		at: row.at,
		text: row.redacted === null ? words : "",
		attachments: [],
		vote:
			row.vote === null ? undefined : ({ HELPFUL: "up", NOT_HELPFUL: "down" } as const)[row.vote],
		deleted: Boolean(row.redacted),
	};
	kv.put(`message:${String(position).padStart(16, "0")}`, message);
	kv.put(`basis:${row.id}`, { ...metadata, payload: row.redacted === null ? payload : null });
	rememberSlackQuestion(kv, row);
}
export async function causeKey(sourceName: string, request: string) {
	return `cause:${await sha(JSON.stringify([sourceName, request]))}`;
}
// The old submission key bound the question to the same words and conversation.
// After erasure only the key remains. It must still prevent a second dispatch.
export function repeatedQuestion(journal: Journal, turn: string, { event, cause, to }: Notice) {
	if (event.kind !== "message" || event.message.sender !== to.person) {
		return false;
	}
	const original = journal
		.rows<Posted>("message:")
		.find((m) => m.turnId === turn && m.sender !== "mentor");
	if (!original || original.deleted === true || original.text !== event.message.text) {
		return false;
	}
	const room = event.message.conversation;
	if (cause.source === "slack") {
		return (
			room.kind === "dm" &&
			cause.id === `slack:${room.connection}:${room.channel}:${event.message.nativeId}`
		);
	}
	return (
		room.kind === "app" &&
		original.request === cause.id &&
		original.conversation.id === room.id &&
		event.message.nativeId === cause.id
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
	journal.log({
		cause: { source: "history", id: row.id, at: row.at },
		conversation: id,
		decision: row.id,
		run: row.run,
		kind: "turn",
		state: row.status,
	});
}
export async function restore(
	storage: DurableObjectStorage,
	journal: Journal,
	workspace: string,
	request: z.infer<typeof transfer>,
) {
	const { row, ordinal, previous, owner } = request;
	const { kv } = storage;
	if (
		kv.get<boolean>("revoked") === true ||
		(row && (row.workspace !== workspace || row.person !== owner.person))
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
		row.type === "turn" && row.surface !== "SYSTEM"
			? await causeKey(row.surface.toLowerCase(), row.request)
			: undefined;
	return storage.transactionSync(() => {
		const position = journal.next();
		const roomKey = `original:${row.type === "room" ? row.id : row.conversation}`;
		if (row.type === "room") {
			const id = row.parent !== null && row.fork !== null ? `thread:${row.fork}` : "main";
			if (journal.room(id)) {
				throw new Error("Duplicate room");
			}
			journal.timeline.open(id, row.id);
			journal.ensure({ kind: "app", id });
			if (row.parent === null) {
				kv.put("epoch", Number(row.epoch));
			} else {
				kv.put(`parent:${id}`, "main");
			}
			kv.put(roomKey, id);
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
