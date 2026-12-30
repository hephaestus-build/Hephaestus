import type { Message } from "#src/contract/mentor.ts";
import type { Turn } from "./journal.ts";
import type { Inspection } from "./wire.ts";

export type Posted = Message & {
	id: string;
	position: number;
	vote?: "up" | "down";
	deleted?: boolean;
	turnId?: string;
	edited?: string;
	request?: string;
	surface?: string;
	imported?: boolean;
	change?: number;
	result?: string;
};
type Kind = "FILES" | "REPOSITORY" | "CONVERSATION_SEARCH";
type Use = { kind: Kind; count: number };
type State = {
	id: string;
	conversation: string;
	requestId: string;
	createdAt: string;
	status: string;
	surface: string;
	attempt: number;
	change: number;
	finishedAt?: string;
	error?: string;
	page?: boolean;
	read: Use[];
	missing: Use[];
	activity?: "TOOL" | "THINKING" | "WRITING";
	tool?: string;
	partialText?: string;
	delivery?: string;
};
const main = "main";
const parent = (room: string) => (room.startsWith("thread:") ? room.slice(7) : undefined);
const publicRoom = (room: string) => !room.startsWith("board:") && !room.startsWith("shared:");
const root = (room: string) => (room.startsWith("dm:") ? main : room);
// A projection of the inbox for the conversation HTTP and live clients. Do not copy the transcript.
export class Timeline {
	private kv: SyncKvStorage;
	constructor(kv: SyncKvStorage) {
		this.kv = kv;
	}
	get epoch() {
		return this.kv.get<number>("epoch") ?? 0;
	}
	open(room: string, original?: string) {
		if (!publicRoom(room)) return;
		const key = "conversation:" + root(room);
		if (!this.kv.get(key)) this.kv.put(key, original ?? crypto.randomUUID());
	}
	location(m: Posted) {
		if (m.conversation.kind === "shared") return {};
		const room = m.conversation.id;
		const parentEntryId = parent(room);
		return {
			entryId: m.id,
			parentEntryId,
			roomId: parentEntryId ? this.kv.get<string>("parent:" + room) : root(room),
		};
	}
	private conversation(room: string) {
		return this.kv.get<string>("conversation:" + root(room));
	}
	forget(room: string) {
		for (const [key, state] of this.kv.list<State>({ prefix: "status:" }))
			if (state.conversation === room) this.kv.delete(key);
	}
	state(id: string) {
		return this.kv.get<State>("status:" + id);
	}
	start(turn: Turn) {
		if (turn.board || turn.room.kind === "shared") return;
		this.kv.put("status:" + turn.id, {
			id: turn.id,
			conversation: turn.room.id,
			requestId: turn.cause.id,
			createdAt: turn.cause.at,
			status: "QUEUED",
			surface:
				turn.cause.source === "app" ? "APP" : turn.cause.source === "slack" ? "SLACK" : "SYSTEM",
			attempt: 0,
			change: turn.position,
			page: turn.pageContext !== undefined,
			read: [],
			missing: [],
		} satisfies State);
	}
	progress(turn: Turn, change: number, activity: State["activity"], tool?: string, text?: string) {
		const state = this.state(turn.id);
		if (!state || state.finishedAt) return;
		this.kv.put("status:" + turn.id, {
			...state,
			change,
			attempt: 1,
			status: "RUNNING",
			activity,
			tool,
			partialText: text,
		});
	}
	used(turn: Turn, kind: Kind, ok: boolean) {
		const state = this.state(turn.id);
		if (!state || state.finishedAt) return;
		const list = ok ? state.read : state.missing;
		const prior = list.find((item) => item.kind === kind);
		if (prior) prior.count++;
		else list.push({ kind, count: 1 });
		this.kv.put("status:" + turn.id, state);
	}
	end(turn: Turn, change: number, status: string, reason?: string) {
		const state = this.state(turn.id);
		if (!state) return;
		const stopped = reason === "Stopped by owner" || reason === "Superseded";
		const failed = status === "failed" || (status === "refused" && !stopped);
		this.kv.put("status:" + turn.id, {
			...state,
			change,
			status: stopped ? "STOPPED" : failed ? "FAILED" : "DONE",
			finishedAt: new Date().toISOString(),
			partialText: undefined,
			delivery:
				status === "confirmed"
					? "DELIVERED"
					: status === "pending"
						? "PENDING"
						: status === "uncertain"
							? "UNCERTAIN"
							: "FAILED",
			error: failed ? reason : undefined,
		});
	}
	settle(id: string, change: number, status: string) {
		const state = this.state(id);
		if (!state || state.surface !== "SLACK" || state.delivery === "DELIVERED") return;
		this.kv.put("status:" + id, {
			...state,
			change,
			delivery:
				status === "confirmed" ? "DELIVERED" : status === "uncertain" ? "UNCERTAIN" : "FAILED",
		});
	}
	mark(at: string, room: string) {
		const previous = this.kv.get<string>("read:" + room);
		if (
			this.conversation(room) &&
			Date.parse(at) <= Date.now() &&
			(!previous || Date.parse(previous) < Date.parse(at))
		)
			this.kv.put("read:" + room, at);
	}
	private turn(state: State) {
		const running = state.status === "RUNNING";
		const activity = state.activity ?? "THINKING";
		return {
			id: state.id,
			conversationId: this.conversation(state.conversation),
			parentEntryId: parent(state.conversation),
			requestId: state.requestId,
			status: state.status,
			attempt: state.attempt,
			scopeEpoch: this.epoch,
			surface: state.surface,
			phase: running ? "WORKING" : undefined,
			maxAttempts: 1,
			partial: running
				? {
						activity,
						tool: state.tool,
						stage:
							activity === "TOOL"
								? "Checking the work"
								: activity === "WRITING"
									? "Writing a reply"
									: "Thinking",
						text: state.partialText ?? "",
					}
				: undefined,
			error: state.error,
			failureReason: state.error ? "UNKNOWN" : undefined,
			createdAt: state.createdAt,
			finishedAt: state.finishedAt,
		};
	}
	inspect(q: Extract<Inspection, { op: "timeline" }>, position: number) {
		if (q.section === "changes" && q.after === position) return { position };
		const focus = q.conversation ?? main;
		const inScope = (room: string) =>
			q.section === "submission" ||
			q.section === "entry" ||
			q.section === "turn" ||
			q.section === "thread" ||
			root(room) === focus ||
			(parent(room) !== undefined && this.kv.get("parent:" + room) === focus);
		const rows = Array.from(
			this.kv.list<Posted>({ prefix: "message:" }),
			([, value]) => value,
		).filter(
			(m) =>
				m.conversation.kind !== "shared" &&
				publicRoom(m.conversation.id) &&
				inScope(m.conversation.id),
		);
		const states = Array.from(
			this.kv.list<State>({ prefix: "status:" }),
			([, value]) => value,
		).filter((s) => inScope(s.conversation));
		const summaries = new Map<
			string,
			{
				conversationId?: string;
				parentEntryId: string;
				replyCount: number;
				lastReplyAt: string;
				latestSeq: number;
			}
		>();
		let lastAnswerAt: string | undefined,
			latestSeq = 0;
		for (const m of rows) {
			const room = m.conversation.id;
			if (
				m.sender === "mentor" &&
				!m.deleted &&
				(!lastAnswerAt || Date.parse(m.at) > Date.parse(lastAnswerAt))
			)
				lastAnswerAt = m.at;
			const id = parent(room);
			if (id)
				summaries.set(id, {
					conversationId: this.conversation(room),
					parentEntryId: id,
					replyCount: (summaries.get(id)?.replyCount ?? 0) + 1,
					lastReplyAt: m.at,
					latestSeq: m.position,
				});
			else latestSeq = m.position;
		}
		const snapshot = {
			id: this.conversation(focus),
			latestSeq,
			scopeEpoch: this.epoch,
			activeTurns: states
				.filter((s) => !s.finishedAt)
				.sort((a, b) => a.createdAt.localeCompare(b.createdAt))
				.map((s) => this.turn(s)),
			threads: Array.from(summaries.values())
				.sort((a, b) => b.latestSeq - a.latestSeq)
				.slice(0, 50),
			lastAnswerAt,
			lastReadAt: this.kv.get("read:" + focus),
		};
		const entry = (m: Posted) => {
			const user = m.sender !== "mentor",
				t = m.turnId ? this.state(m.turnId) : undefined;
			return {
				id: m.id,
				conversationId: this.conversation(m.conversation.id),
				parentEntryId: parent(m.conversation.id),
				seq: m.position,
				kind: user ? "USER" : "ANSWER",
				surface: m.surface ?? t?.surface ?? "APP",
				text: m.text,
				requestId: m.request ?? (user ? t?.requestId : undefined),
				turnId: m.turnId,
				turnStatus: user ? t?.status : undefined,
				turnError: user ? t?.error : undefined,
				createdAt: m.at,
				editedAt: m.edited,
				slackDelivery: user && t?.surface === "SLACK" ? (t.delivery ?? "PENDING") : undefined,
				deleted: m.deleted ?? false,
				vote: m.vote === "up" ? "HELPFUL" : m.vote === "down" ? "NOT_HELPFUL" : undefined,
				links: [],
				thread: summaries.get(m.id),
				used:
					user || m.deleted
						? undefined
						: {
								recorded: !!t,
								read: t?.read ?? [],
								couldNotCheck: t?.missing ?? [],
								cited: !!m.result,
								askedFromPage: t?.page ?? false,
								refs: [],
							},
				imported: m.imported,
				result: m.result,
				room: m.conversation.id,
				nativeId: m.nativeId,
				scopeEpoch: this.epoch,
			};
		};
		const page = (room: string) => {
			const matches = rows.filter(
				(m) => root(m.conversation.id) === room && m.position < (q.before ?? Infinity),
			);
			const content = matches.slice(-(q.size ?? 50)).map(entry);
			return {
				content,
				nextCursor: matches.length > content.length ? String(content[0]?.seq) : undefined,
			};
		};
		const selected = rows.find((m) => m.id === q.id);
		const state = states.find((s) => s.id === q.id);
		switch (q.section) {
			case "snapshot":
				return snapshot;
			case "changes":
				return {
					snapshot,
					position,
					turns: states.filter((s) => s.change > (q.after ?? position)).map((s) => this.turn(s)),
					entries: rows
						.filter(
							(m) =>
								Math.max(
									m.change ?? m.position,
									m.turnId ? (this.state(m.turnId)?.change ?? 0) : 0,
								) > (q.after ?? position),
						)
						.map(entry),
				};
			case "page":
				return { scopeEpoch: this.epoch, ...page(focus) };
			case "entry":
				return selected ? entry(selected) : null;
			case "thread":
				return selected && parent(selected.conversation.id) === undefined
					? {
							scopeEpoch: this.epoch,
							parent: entry(selected),
							conversationId: this.conversation("thread:" + selected.id),
							replies: page("thread:" + selected.id),
						}
					: null;
			case "turn":
				return state ? { ...this.turn(state), room: state.conversation } : null;
			case "submission": {
				const turn = states.find((s) => s.requestId === q.id && s.surface === "APP");
				const question = turn
					? rows.find((m) => m.turnId === turn.id && m.sender !== "mentor")
					: undefined;
				return turn && question ? { turn: this.turn(turn), question: entry(question) } : null;
			}
		}
	}
}
