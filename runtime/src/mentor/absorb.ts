import type { Activity, Conversation } from "#src/contract/mentor.ts";
import type { Journal, Job, Rule } from "./journal.ts";
import type { Posted, State } from "./timeline.ts";

export interface Incoming {
	source: string;
	offset: number;
	progress: number;
	cursor?: string;
	ready?: boolean;
	aliases?: [string, string][];
}

export type Receipt = { position: number; person?: string } & (
	| { digest: string }
	| { importedTurn: string }
);

const positionKey = (prefix: string, n: number) => prefix + String(n).padStart(16, "0");

// Never move Pi state, payment grants, pending turns, or delivery authority. Copy the
// journal, including the edges that let a later deletion retract dependent answers.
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
	if (key.startsWith("activity:")) {
		return { kind: "activity", value: kv.get<Activity & { position: number }>(key) } as const;
	}
	if (key.startsWith("cause:")) {
		return { kind: "cause", value: kv.get<Receipt>(key) } as const;
	}
	if (key.startsWith("read:")) {
		return { kind: "read", value: kv.get<string>(key) } as const;
	}
	if (key.startsWith("task:")) {
		return { kind: "task", value: kv.get<Job>(key) } as const;
	}
	if (key.startsWith("rule:")) {
		return { kind: "rule", value: kv.get<Rule>(key) } as const;
	}
	if (key.startsWith("note:")) {
		return {
			kind: "note",
			value: kv.get<{ id: string; revision: string; text: string }>(key),
		} as const;
	}
	if (/^(?:room|parent|conversation|erased|slack):/u.test(key)) {
		return {
			kind: "room",
			value: kv.get<string | boolean | (Conversation & { archived: boolean })>(key),
		} as const;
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
	// The same client id can name a different job in each object. Give its activity
	// and its current state one new id, even when they arrive in different pages.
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
	const reply = (id: string) => (/^reply:\d+$/u.test(id) ? `reply:${source}:${id.slice(6)}` : id);
	const moveMessage = (message: Posted) => {
		const position = offset + message.position;
		kv.put(positionKey("message:", position), {
			...message,
			position,
			change: message.change === undefined ? undefined : offset + message.change,
			sender: message.sender === source ? target : message.sender,
			nativeId: message.sender === "mentor" ? reply(message.nativeId) : message.nativeId,
		});
	};
	const moveActivity = (activity: Activity & { position: number }) => {
		const position = offset + activity.position;
		kv.put(positionKey("activity:", position), {
			...activity,
			position,
			...("decision" in activity && /^\d+$/u.test(activity.decision)
				? { decision: String(offset + Number(activity.decision)) }
				: {}),
			...(activity.kind === "task"
				? { task: { ...activity.task, task: localId("task", activity.task.task) } }
				: {}),
			...(activity.kind === "automation"
				? {
						automation: { ...activity.automation, id: localId("rule", activity.automation.id) },
					}
				: {}),
			...(activity.kind === "delivery" ? { copy: reply(activity.copy) } : {}),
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
			case "activity": {
				moveActivity(data.value);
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
			case "task":
			case "rule":
			case "note": {
				const id = localId(data.kind, key.slice(data.kind.length + 1));
				kv.put(`${data.kind}:${id}`, {
					...data.value,
					[data.kind === "task" ? "task" : "id"]: id,
				});
				break;
			}
			case "room": {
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
		journal.finish(turn, { state: "refused", reason: "Superseded" });
	}
	journal.reset();
}
