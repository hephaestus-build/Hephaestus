import type { Conversation, Entry, Note } from "#src/contract/session.ts";
import { self, type Journal } from "#src/session/journal.ts";
import type { Posted, State } from "#src/session/timeline.ts";
import { sha } from "#src/transport.ts";

export interface Incoming {
	source: string;
	offset: number;
	progress: number;
	cursor?: string;
	ready?: boolean;
	aliases?: [string, string][];
}

// The answer to an input that was accepted once. A second delivery gets the same answer.
export interface Receipt {
	position: number;
	person?: string;
	digest: string;
	value?: { position: number; ended?: object };
}
// Where it is kept, by the key that Java sent the input with.
export const receiptKey = async (key: string) => `cause:${await sha(key)}`;

const positionKey = (prefix: string, n: number) => prefix + String(n).padStart(16, "0");

// Never move a transcript, a payment grant, a pending turn or a call that is owed. Copy the
// store, including the edges that let a later deletion retract dependent answers.
function row(kv: SyncKvStorage, key: string) {
	if (key.startsWith("message:")) {
		return { kind: "message", value: kv.get<Posted>(key) } as const;
	}
	if (key.startsWith("uses:")) {
		return { kind: "uses", value: kv.get<number[]>(key) } as const;
	}
	if (key.startsWith("status:")) {
		return { kind: "status", value: kv.get<State>(key) } as const;
	}
	if (key.startsWith("entry:")) {
		return { kind: "entry", value: kv.get<Entry>(key) } as const;
	}
	if (key.startsWith("cause:")) {
		return { kind: "cause", value: kv.get<Receipt>(key) } as const;
	}
	if (key.startsWith("read:")) {
		return { kind: "read", value: kv.get<string>(key) } as const;
	}
	if (key.startsWith("note:")) {
		return { kind: "note", value: kv.get<Note>(key) } as const;
	}
	if (key.startsWith("room:")) {
		return { kind: "room", value: kv.get<Conversation>(key) } as const;
	}
	if (/^(?:parent|conversation|erased|original|forgot):/u.test(key)) {
		return { kind: "link", value: kv.get<string | boolean>(key) } as const;
	}
}
export function transferPage(kv: SyncKvStorage, cursor?: string) {
	const keys = Array.from(kv.list({ startAfter: cursor, limit: 32 }), ([key]) => key);
	return {
		rows: keys.map((key) => ({ key, data: row(kv, key) })),
		cursor: keys.length === 32 ? keys.at(-1) : undefined,
	};
}

export function append(
	kv: SyncKvStorage,
	transfer: Incoming,
	target: string,
	batch: ReturnType<typeof transferPage>,
) {
	const { offset, source } = transfer;
	// The same id can name a different note in each store. Give the incoming one a new id.
	const aliases = new Map(transfer.aliases);
	const localId = (kind: string, id: string) => {
		const key = `${kind}:${id}`;
		if (kv.get(key) === undefined) {
			return id;
		}
		const alias = aliases.get(key) ?? crypto.randomUUID();
		aliases.set(key, alias);
		return alias;
	};
	const person = (id: string) => (id === source ? target : id);
	const circle = <T extends Conversation["readers"]>(readers: T) =>
		"people" in readers ? { people: readers.people.map(person) } : readers;
	const reply = (id: string) => (/^reply:\d+$/u.test(id) ? `reply:${source}:${id.slice(6)}` : id);
	const moveMessage = (message: Posted) => {
		const position = offset + message.position;
		kv.put(positionKey("message:", position), {
			...message,
			position,
			change: message.change === undefined ? undefined : offset + message.change,
			sender: person(message.sender),
			nativeId: message.sender === self ? reply(message.nativeId) : message.nativeId,
		});
	};
	const moveEntry = ({ n, cause, body, at }: Entry) => {
		kv.put(positionKey("entry:", offset + n), {
			n: offset + n,
			at,
			cause: cause.source === "person" ? { ...cause, id: person(cause.id) } : cause,
			body: {
				...body,
				...("sender" in body ? { sender: person(body.sender) } : {}),
				...("by" in body ? { by: person(body.by) } : {}),
				...("act" in body && body.act === "said" ? { message: reply(body.message) } : {}),
			},
		});
	};
	const read = (key: string, value: string) => {
		const kept = kv.get<string>(key);
		if (kept === undefined || Date.parse(kept) < Date.parse(value)) {
			kv.put(key, value);
		}
	};
	for (const { key, data } of batch.rows) {
		if (data?.value === undefined) {
			continue;
		}
		switch (data.kind) {
			case "message": {
				moveMessage(data.value);
				break;
			}
			case "uses": {
				kv.put(
					positionKey("uses:", offset + Number(key.slice(5))),
					data.value.map((n) => offset + n),
				);
				break;
			}
			case "status": {
				kv.put(key, { ...data.value, change: offset + data.value.change });
				break;
			}
			case "entry": {
				moveEntry(data.value);
				break;
			}
			case "cause": {
				if (kv.get(key) === undefined) {
					kv.put(key, {
						...data.value,
						position: offset + data.value.position,
						person: data.value.person ?? source,
					});
				}
				break;
			}
			case "read": {
				read(key, data.value);
				break;
			}
			case "note": {
				const note = data.value;
				kv.put(`note:${localId("note", note.id)}`, {
					...note,
					id: localId("note", note.id),
					about: note.about.map(person),
					by: person(note.by),
					readers: circle(note.readers),
				} satisfies Note);
				break;
			}
			case "room": {
				if (kv.get(key) === undefined) {
					kv.put(key, {
						...data.value,
						readers: circle(data.value.readers),
						members: data.value.members.map(person),
					} satisfies Conversation);
				}
				break;
			}
			case "link": {
				if (kv.get(key) === undefined) {
					kv.put(key, data.value);
				}
				break;
			}
		}
	}
	const progress = transfer.progress + 1;
	kv.put("incoming", {
		...transfer,
		progress,
		aliases: [...aliases],
		cursor: batch.cursor,
		ready: batch.cursor === undefined,
	});
	return progress;
}

export function interrupt(journal: Journal) {
	for (const turn of journal.pending()) {
		journal.finish(turn, { state: "superseded", reason: "Superseded" });
	}
	journal.reset();
}
