import type { Activity, Copied, Said, Surface } from "#src/reviews/workflows/contract/session.ts";
import type { Turn } from "./conversations.ts";
import type { Inspection } from "./wire.ts";

const self = "hephaestus";
// The words for the person when an admin, and not the person, stopped the turn.
export const paused = "paused";
export const outdated = "outdated";
const stops = new Map<string | undefined, string>([
	[outdated, "The work changed while Hephaestus waited."],
	[paused, "Hephaestus is paused on this instance. An instance admin stopped it. Ask again later."],
]);
export const retries = 4;
export type Posted = Said & {
	id: string;
	position: number;
	vote?: "up" | "down";
	deleted?: boolean;
	turnId?: string;
	edited?: string;
	change?: number;
	copied?: Copied;
	links?: Link[];
};
// An observation that an answer is about, with the personal session's sentence about it. Java reads the observation again
// for each reader. The sentence is a part of the answer and goes when the answer goes.
export interface Link {
	kind: "CHECK";
	id: string;
	text: string;
}
type Kind = "FILES" | "REPOSITORY" | "CONVERSATION_SEARCH";
interface Use {
	kind: Kind;
	count: number;
}
export interface State {
	source: string;
	outcome?: string;
	id: string;
	conversation: string;
	requestId: string;
	createdAt: string;
	status: string;
	surface: string;
	attempt: number;
	maxAttempts?: number;
	change: number;
	finishedAt?: string;
	error?: string;
	read: Use[];
	missing: Use[];
	activity?: "TOOL" | "THINKING" | "WRITING";
	tool?: string;
	partialText?: string;
	delivery?: string;
}
function surface(asked: Surface | undefined) {
	if (asked === undefined) {
		return "SYSTEM";
	}
	return asked.kind === "app" ? "APP" : "TOOL";
}
function deliveryState(status: string) {
	if (status === "confirmed") {
		return "DELIVERED";
	}
	if (status === "pending") {
		return "PENDING";
	}
	return status === "uncertain" ? "UNCERTAIN" : "FAILED";
}
const changed = (m: Posted, state?: State) => Math.max(m.change ?? m.position, state?.change ?? 0);
const parent = (room: string) => (room.startsWith("thread:") ? room.slice(7) : undefined);
// A projection of the conversations for the HTTP and live clients. Do not copy the transcript.
export class Timeline {
	private readonly kv: SyncKvStorage;
	constructor(kv: SyncKvStorage) {
		this.kv = kv;
	}
	get epoch() {
		return this.kv.get<number>("epoch") ?? 0;
	}
	// A conversation has a public id.
	open(room: string) {
		const key = `conversation:${room}`;
		if (this.kv.get(key) === undefined) {
			const original = crypto.randomUUID();
			this.kv.put(key, original);
			this.kv.put(`original:${original}`, room);
		}
	}
	// The conversation behind an address: its own name, or its public id.
	named(room: string) {
		return this.kv.get<string>(`original:${room}`) ?? room;
	}
	location(m: Posted) {
		const room = m.conversation;
		const parentEntryId = parent(room);
		return {
			entryId: m.id,
			parentEntryId,
			roomId: parentEntryId === undefined ? room : this.kv.get<string>(`parent:${room}`),
		};
	}
	private conversation(room: string) {
		return this.kv.get<string>(`conversation:${room}`);
	}
	forget(room: string) {
		for (const [key, state] of this.kv.list<State>({ prefix: "status:" })) {
			if (state.conversation === room) {
				this.kv.delete(key);
			}
		}
	}
	state(id: string) {
		return this.kv.get<State>(`status:${id}`);
	}
	start(turn: Turn, at: string) {
		this.kv.put(`status:${turn.id}`, {
			id: turn.id,
			conversation: turn.room,
			requestId: turn.request,
			source: turn.cause.source,
			createdAt: at,
			status: "QUEUED",
			surface: surface(turn.asked?.surface),
			attempt: 0,
			maxAttempts: retries + 1,
			change: turn.position,
			read: [],
			missing: [],
		} satisfies State);
	}
	progress(
		turn: Turn,
		change: number,
		activity: State["activity"],
		tool?: string,
		text?: string,
		attempt = 1,
	) {
		const state = this.state(turn.id);
		if (!state || state.finishedAt !== undefined) {
			return;
		}
		this.kv.put(`status:${turn.id}`, {
			...state,
			change,
			attempt: Math.max(state.attempt, attempt),
			status: "RUNNING",
			activity,
			tool,
			partialText: text,
		});
	}
	used(turn: Turn, kind: Kind, ok: boolean) {
		const state = this.state(turn.id);
		if (!state || state.finishedAt !== undefined) {
			return;
		}
		const list = ok ? state.read : state.missing;
		const prior = list.find((item) => item.kind === kind);
		if (prior) {
			prior.count += 1;
		} else {
			list.push({ kind, count: 1 });
		}
		this.kv.put(`status:${turn.id}`, state);
	}
	end(turn: Turn, change: number, status: string, reason?: string) {
		const state = this.state(turn.id);
		if (!state) {
			return;
		}
		const stopped = status === "stopped" || status === "superseded";
		const failed = status === "failed" || status === "refused";
		const terminal = failed ? "FAILED" : "DONE";
		let outcome = status;
		if (stopped) {
			outcome = "stopped";
		}
		if (failed) {
			outcome = "failed";
		}
		if (status === "confirmed") {
			outcome = "said";
		}
		this.kv.put(`status:${turn.id}`, {
			...state,
			change,
			status: stopped ? "STOPPED" : terminal,
			finishedAt: new Date().toISOString(),
			outcome,
			partialText: undefined,
			delivery: deliveryState(status),
			error: failed ? reason : stops.get(reason),
		});
	}
	settle(id: string, change: number, status: string) {
		const state = this.state(id);
		if (!state || state.surface !== "TOOL" || state.delivery === "DELIVERED") {
			return;
		}
		this.kv.put(`status:${id}`, {
			...state,
			change,
			delivery: deliveryState(status),
		});
	}
	mark(at: string, room: string) {
		const previous = this.kv.get<string>(`read:${room}`);
		if (
			this.conversation(room) !== undefined &&
			Date.parse(at) <= Date.now() &&
			(previous === undefined || Date.parse(previous) < Date.parse(at))
		) {
			this.kv.put(`read:${room}`, at);
		}
	}
	// The activity page follows the same edits and removals as the conversation.
	activity(after: number) {
		const rows: Activity[] = [];
		for (const [, state] of this.kv.list<State>({ prefix: "status:" })) {
			if (state.change <= after || state.finishedAt === undefined || state.outcome === undefined) {
				continue;
			}
			rows.push({
				position: state.change,
				at: state.finishedAt,
				source: state.source,
				kind: state.outcome,
				conversation: state.conversation,
				reason: state.error,
			});
		}
		for (const [, m] of this.kv.list<Posted>({ prefix: "message:" })) {
			const position = m.change ?? m.position;
			if (position <= after || m.deleted === true || m.sender === self) {
				continue;
			}
			rows.push({
				position,
				at: m.edited ?? m.at,
				source: "person",
				kind: m.edited === undefined ? "said" : "edited",
				conversation: m.conversation,
			});
		}
		return rows.toSorted((a, b) => a.position - b.position).slice(0, 51);
	}
	private turn(state: State) {
		const running = state.status === "RUNNING";
		const activity = state.activity ?? "THINKING";
		return {
			id: state.id,
			position: state.change,
			conversationId: this.conversation(state.conversation),
			parentEntryId: parent(state.conversation),
			requestId: state.requestId,
			status: state.status,
			attempt: state.attempt,
			scopeEpoch: this.epoch,
			surface: state.surface,
			phase: running ? "WORKING" : undefined,
			maxAttempts: state.maxAttempts ?? 1,
			partial: running
				? {
						activity,
						tool: state.tool,
						stage: { TOOL: "Checking the work", WRITING: "Writing a reply", THINKING: "Thinking" }[
							activity
						],
						text: state.partialText ?? "",
					}
				: undefined,
			error: state.error,
			failureReason: state.error === undefined ? undefined : "UNKNOWN",
			createdAt: state.createdAt,
			finishedAt: state.finishedAt,
		};
	}
	private summarize(rows: Posted[], states: Map<string, State>, focus: string, position: number) {
		const summaries = new Map<
			string,
			{
				conversationId?: string;
				parentEntryId: string;
				position: number;
				replyCount: number;
				lastReplyAt: string;
				latestSeq: number;
			}
		>();
		let lastAnswerAt: string | undefined;
		let latestSeq = 0;
		for (const m of rows) {
			const room = m.conversation;
			if (
				m.sender === self &&
				m.deleted !== true &&
				(lastAnswerAt === undefined || Date.parse(m.at) > Date.parse(lastAnswerAt))
			) {
				lastAnswerAt = m.at;
			}
			const id = parent(room);
			if (id === undefined) {
				latestSeq = m.position;
			} else {
				const prior = summaries.get(id);
				summaries.set(id, {
					position: Math.max(
						prior?.position ?? 0,
						changed(m, m.turnId === undefined ? undefined : states.get(m.turnId)),
					),
					conversationId: this.conversation(room),
					parentEntryId: id,
					replyCount: (prior?.replyCount ?? 0) + 1,
					lastReplyAt: m.at,
					latestSeq: m.position,
				});
			}
		}
		const snapshot = {
			position,
			id: this.conversation(focus),
			latestSeq,
			scopeEpoch: this.epoch,
			activeTurns: [...states.values()]
				.filter((s) => s.status === "QUEUED" || s.status === "RUNNING")
				.toSorted((a, b) => a.createdAt.localeCompare(b.createdAt))
				.map((s) => this.turn(s)),
			threads: [...summaries.values()].toSorted((a, b) => b.latestSeq - a.latestSeq).slice(0, 50),
			lastAnswerAt,
			lastReadAt: this.kv.get(`read:${focus}`),
		};
		return { summaries, snapshot };
	}
	private static usage(m: Posted, t: State | undefined) {
		return m.sender !== self || m.deleted === true
			? undefined
			: {
					recorded: Boolean(t),
					read: t?.read ?? [],
					couldNotCheck: t?.missing ?? [],
					refs: [],
				};
	}
	private states(inScope: (room: string) => boolean) {
		const states = new Map<string, State>();
		for (const [, state] of this.kv.list<State>({ prefix: "status:" })) {
			if (inScope(state.conversation)) {
				states.set(state.id, state);
			}
		}
		return states;
	}
	private focus(q: Extract<Inspection, { op: "timeline" }>, standing: string) {
		return q.section === "entries" || q.conversation === undefined
			? standing
			: this.named(q.conversation);
	}
	inspect(q: Extract<Inspection, { op: "timeline" }>, position: number, standing: string) {
		if (q.section === "changes" && q.after === position) {
			return { position };
		}
		const focus = this.focus(q, standing);
		const inScope = (room: string) =>
			q.section === "entries" ||
			q.section === "submission" ||
			q.section === "entry" ||
			q.section === "turn" ||
			q.section === "thread" ||
			room === focus ||
			(parent(room) !== undefined && this.kv.get(`parent:${room}`) === focus);
		const rows = Array.from(
			this.kv.list<Posted>({ prefix: "message:" }),
			([, value]) => value,
		).filter((m) => inScope(m.conversation));
		const states = this.states(inScope);
		const { summaries, snapshot } = this.summarize(rows, states, focus, position);
		const turnOf = (m: Posted) => (m.turnId === undefined ? undefined : states.get(m.turnId));
		// A reply also changes the summary embedded in the parent entry.
		const entryPosition = (m: Posted) =>
			Math.max(changed(m, turnOf(m)), summaries.get(m.id)?.position ?? 0);
		const entry = (m: Posted) => {
			const user = m.sender !== self;
			const t = turnOf(m);
			return {
				id: m.id,
				conversationId: this.conversation(m.conversation),
				parentEntryId: parent(m.conversation),
				seq: m.position,
				position: entryPosition(m),
				kind: user ? "USER" : "ANSWER",
				surface: surface(m.surface),
				text: m.text,
				about: m.about,
				requestId: user ? t?.requestId : undefined,
				turnId: m.turnId,
				turnStatus: user ? t?.status : undefined,
				turnError: user ? t?.error : undefined,
				createdAt: m.at,
				editedAt: m.edited,
				delivery: user && t?.surface === "TOOL" ? (t.delivery ?? "PENDING") : undefined,
				deleted: m.deleted ?? false,
				vote: m.vote === undefined ? undefined : { up: "HELPFUL", down: "NOT_HELPFUL" }[m.vote],
				links: m.links ?? [],
				thread: summaries.get(m.id),
				used: Timeline.usage(m, t),
				room: m.conversation,
				nativeId: m.nativeId,
				scopeEpoch: this.epoch,
			};
		};
		if (q.section === "entries") {
			const byId = new Map(rows.map((row) => [row.id, row]));
			return {
				entries: q.ids.flatMap((id) => {
					const row = byId.get(id);
					return !row || row.deleted === true ? [] : [entry(row)];
				}),
			};
		}
		const page = (room: string) => {
			const matches = rows.filter(
				(m) => m.conversation === room && m.position < (q.before ?? Infinity),
			);
			const content = matches.slice(-(q.size ?? 50)).map(entry);
			return {
				content,
				nextCursor: matches.length > content.length ? String(content[0]?.seq) : undefined,
			};
		};
		const selected = rows.find((m) => m.id === q.id);
		const state = q.id === undefined ? undefined : states.get(q.id);
		switch (q.section) {
			case "snapshot": {
				return snapshot;
			}
			case "changes": {
				return {
					snapshot,
					position,
					turns: [...states.values()]
						.filter((s) => s.change > (q.after ?? position))
						.map((s) => this.turn(s)),
					entries: rows.filter((m) => entryPosition(m) > (q.after ?? position)).map(entry),
				};
			}
			case "page": {
				return { position, scopeEpoch: this.epoch, ...page(focus) };
			}
			case "entry": {
				return selected ? entry(selected) : null;
			}
			case "thread": {
				return selected && parent(selected.conversation) === undefined
					? {
							scopeEpoch: this.epoch,
							position,
							parent: entry(selected),
							conversationId: this.conversation(`thread:${selected.id}`),
							replies: page(`thread:${selected.id}`),
						}
					: null;
			}
			case "turn": {
				return state ? { ...this.turn(state), room: state.conversation } : null;
			}
			case "submission": {
				const turn = [...states.values()].find((s) => s.requestId === q.id && s.surface === "APP");
				const question = turn
					? rows.find((m) => m.turnId === turn.id && m.sender !== self)
					: undefined;
				return turn && question ? { turn: this.turn(turn), question: entry(question) } : null;
			}
		}
	}
}
