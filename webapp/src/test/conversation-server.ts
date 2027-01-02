import { HttpResponse, http, type PathParams } from "msw";

import type {
	Conversation,
	ConversationEntry,
	CursorPageDtoConversationEntry,
	ConversationSubmission,
	ConversationThread,
	ConversationTurn,
	ConversationTurnRequest,
	ConversationVoteRequest,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

type WireEntry = Wire<ConversationEntry>;
type WireTurn = Wire<ConversationTurn>;

const BASE_TIME = Date.parse("2026-10-09T09:00:00Z");

/** The developer's conversation. Each thread has a conversation id of its own. */
const MAIN_CONVERSATION_ID = "c0000000-0000-4000-8000-000000000000";

function beforeOf(request: Request): number | undefined {
	const value = new URL(request.url).searchParams.get("cursor");
	return value === null ? undefined : Number(value);
}

/**
 * the conversation endpoints over an in-memory ledger, so a route test drives the real
 * requests and reads back what the app wrote. Every top-level message and every thread has its own
 * `seq`, as on the server.
 */
export function scopeEpochHeader(scopeEpoch: number, position = 0): Record<string, string> {
	return {
		"X-Conversation-Scope-Epoch": String(scopeEpoch),
		"X-Conversation-Position": String(position),
	};
}

export class ConversationFake {
	readonly entries: WireEntry[] = [];
	readonly turns: WireTurn[] = [];
	/** Every `POST /conversations/{conversationId}/turns` body, a repeated `requestId` included. */
	readonly submissions: ConversationTurnRequest[] = [];
	readonly stops: string[] = [];
	/**
	 * The answer whose commit wins the race with a Stop of a running turn: the Stop then reads the turn
	 * as `DONE`, and this answer is stored. Unset, the Stop wins.
	 */
	committedAnswer: string | undefined;
	readonly votes: { entryId: string; vote: ConversationVoteRequest["vote"] | null }[] = [];
	readonly deletes: string[] = [];
	/** How many times the developer deleted the whole conversation. */
	conversationDeletes = 0;
	/** The read marker the server keeps for the developer, on every device. */
	lastReadAt: string | undefined;
	scopeEpoch = 0;
	readonly pageSize: number;
	readonly workspaceSlug: string;
	private ids = 0;
	position = 0;

	constructor(workspaceSlug = "acme", { pageSize = 50 } = {}) {
		this.workspaceSlug = workspaceSlug;
		this.pageSize = pageSize;
	}

	nextPosition() {
		this.position += 1;
		return this.position;
	}
	private nextId(prefix: string): string {
		this.ids += 1;
		return `${prefix}0000000-0000-4000-8000-${String(this.ids).padStart(12, "0")}`;
	}

	private scope(parentEntryId: string | undefined): WireEntry[] {
		return this.entries.filter((entry) => entry.parentEntryId === parentEntryId);
	}

	/** Stores one message, as Slack, Hephaestus or the app would have written it. */
	add(
		fields: Pick<WireEntry, "kind" | "text"> & Partial<Omit<WireEntry, "kind" | "text">>,
	): WireEntry {
		const scope = this.scope(fields.parentEntryId);
		const seq = (scope.at(-1)?.seq ?? 0) + 1;
		const parent = this.entries.find(({ id }) => id === fields.parentEntryId);
		const entry: WireEntry = {
			id: this.nextId("e"),
			conversationId:
				fields.parentEntryId === undefined
					? MAIN_CONVERSATION_ID
					: (parent?.thread?.conversationId ?? this.nextId("c")),
			position: this.nextPosition(),
			seq,
			surface: "APP",
			createdAt: new Date(BASE_TIME + this.entries.length * 60_000).toISOString(),
			deleted: false,
			links: [],
			...fields,
		};
		this.entries.push(entry);
		const { parentEntryId } = entry;
		if (parentEntryId !== undefined && parent) {
			parent.thread = {
				conversationId: entry.conversationId,
				parentEntryId,
				replyCount: (parent.thread?.replyCount ?? 0) + 1,
				lastReplyAt: entry.createdAt,
				latestSeq: entry.seq,
				position: entry.position,
			};
		}
		return entry;
	}

	addTurn(fields: Pick<WireTurn, "status"> & Partial<WireTurn>): WireTurn {
		const turn: WireTurn = {
			position: this.nextPosition(),
			id: this.nextId("a"),
			conversationId: MAIN_CONVERSATION_ID,
			requestId: this.nextId("b"),
			surface: "APP",
			createdAt: new Date(BASE_TIME).toISOString(),
			attempt: fields.status === "QUEUED" ? 0 : 1,
			maxAttempts: 2,
			scopeEpoch: this.scopeEpoch,
			...fields,
		};
		this.turns.push(turn);
		return turn;
	}

	/** The newest Hephaestus answer still shown, in the conversation or any thread, as the server reports it. */
	private lastAnswerAt(): { lastAnswerAt?: string } {
		// ISO times in UTC sort as text.
		let newest: string | undefined;
		for (const { kind, deleted, createdAt } of this.entries) {
			if (kind === "ANSWER" && !deleted && (newest === undefined || createdAt > newest)) {
				newest = createdAt;
			}
		}
		return newest === undefined ? {} : { lastAnswerAt: newest };
	}

	conversation(): Wire<Conversation> {
		return {
			id: MAIN_CONVERSATION_ID,
			position: this.position,
			latestSeq: this.scope(undefined).at(-1)?.seq ?? 0,
			scopeEpoch: this.scopeEpoch,
			activeTurns: this.turns.filter(({ status }) => status === "QUEUED" || status === "RUNNING"),
			threads: this.scope(undefined).flatMap(({ thread }) => (thread ? [thread] : [])),
			...this.lastAnswerAt(),
			...(this.lastReadAt === undefined ? {} : { lastReadAt: this.lastReadAt }),
		};
	}

	private page(
		scope: WireEntry[],
		before: number | undefined,
	): Wire<CursorPageDtoConversationEntry> {
		const older = before === undefined ? scope : scope.filter(({ seq }) => seq < before);
		const content = older.slice(-this.pageSize);
		const nextCursor = older.length > content.length ? content[0]?.seq : undefined;
		return { content, ...(nextCursor === undefined ? {} : { nextCursor: String(nextCursor) }) };
	}

	handlers() {
		const base = `*/workspaces/${this.workspaceSlug}/mentoring`;
		const conversation = `${base}/conversations/:conversation`;
		return [
			http.get(conversation, () => this.read(this.conversation())),
			http.put<PathParams, { at: string }>(`${conversation}/read`, async ({ request }) => {
				const { at } = await request.json();
				// The server keeps the later time.
				if (this.lastReadAt === undefined || at > this.lastReadAt) {
					this.lastReadAt = at;
				}
				return HttpResponse.json({ lastReadAt: this.lastReadAt, position: this.nextPosition() });
			}),
			http.get(`${conversation}/entries`, ({ request }) =>
				this.read(this.page(this.scope(undefined), beforeOf(request))),
			),
			http.get<{ entryId: string }>(`${base}/entries/:entryId/thread`, ({ params, request }) => {
				const parent = this.entries.find(({ id }) => id === params.entryId);
				if (!parent || parent.parentEntryId !== undefined) {
					return HttpResponse.json({ status: 404 }, { status: 404 });
				}
				return this.read({
					parent,
					...(parent.thread ? { conversationId: parent.thread.conversationId } : {}),
					replies: this.page(this.scope(parent.id), beforeOf(request)),
				} satisfies Wire<ConversationThread>);
			}),
			http.post<PathParams, ConversationTurnRequest>(
				`${conversation}/turns`,
				async ({ request }) => {
					const body = await request.json();
					this.submissions.push(body);
					const turn = this.addTurn({
						status: "QUEUED",
						requestId: body.requestId,
						...(body.parentEntryId === undefined ? {} : { parentEntryId: body.parentEntryId }),
					});
					const stored = this.add({
						kind: "USER",
						text: body.text,
						requestId: body.requestId,
						turnId: turn.id,
						...(body.parentEntryId === undefined ? {} : { parentEntryId: body.parentEntryId }),
					});
					return HttpResponse.json({
						turn,
						question: stored,
					} satisfies Wire<ConversationSubmission>);
				},
			),
			http.patch<{ turnId: string }>(`${base}/turns/:turnId/status`, ({ params }) => {
				const turn = this.turns.find(({ id }) => id === params.turnId);
				if (!turn) {
					return HttpResponse.json({ status: 404 }, { status: 404 });
				}
				this.stops.push(turn.id);
				if (this.committedAnswer !== undefined && turn.status === "RUNNING") {
					this.add({ kind: "ANSWER", text: this.committedAnswer, turnId: turn.id });
					turn.status = "DONE";
				} else if (turn.status === "RUNNING" || turn.status === "QUEUED") {
					turn.status = "STOPPED";
				}
				turn.position = this.nextPosition();
				delete turn.partial;
				return HttpResponse.json(turn);
			}),
			http.put<{ entryId: string }, ConversationVoteRequest>(
				`${base}/entries/:entryId/vote`,
				async ({ params, request }) => {
					const { vote } = await request.json();
					return this.vote(params.entryId, vote);
				},
			),
			http.delete(conversation, () => {
				this.conversationDeletes += 1;
				this.entries.length = 0;
				this.scopeEpoch += 1;
				for (const turn of this.turns) {
					if (turn.status === "RUNNING" || turn.status === "QUEUED") {
						turn.status = "STOPPED";
						delete turn.partial;
					}
				}
				return new HttpResponse(null, {
					status: 204,
					headers: scopeEpochHeader(this.scopeEpoch),
				});
			}),
			http.delete<{ entryId: string }>(`${base}/entries/:entryId/vote`, ({ params }) =>
				this.vote(params.entryId, null),
			),
			http.delete<{ entryId: string }>(`${base}/entries/:entryId`, ({ params }) => {
				const entry = this.entries.find(({ id }) => id === params.entryId);
				if (entry && !entry.deleted) {
					this.deletes.push(entry.id);
					entry.deleted = true;
					entry.text = "";
					this.scopeEpoch += 1;
					for (const turn of this.turns) {
						if (turn.status === "RUNNING") {
							turn.status = "STOPPED";
							delete turn.partial;
						}
					}
				}
				return new HttpResponse(null, {
					status: 204,
					headers: scopeEpochHeader(this.scopeEpoch),
				});
			}),
		];
	}

	/** A read's answer, in the scope it was read in, as every conversation read carries it. */
	read(body: object, scopeEpoch = this.scopeEpoch) {
		return HttpResponse.json(body, { headers: scopeEpochHeader(scopeEpoch, this.position) });
	}

	private vote(entryId: string, vote: ConversationVoteRequest["vote"] | null) {
		const entry = this.entries.find(({ id }) => id === entryId);
		if (!entry) {
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}
		entry.position = this.nextPosition();
		this.votes.push({ entryId, vote });
		if (vote === null) {
			delete entry.vote;
		} else {
			entry.vote = vote;
		}
		return HttpResponse.json(entry);
	}
}
