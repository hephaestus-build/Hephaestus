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
export function scopeEpochHeader(scopeEpoch: number): Record<string, string> {
	return { "X-Conversation-Scope-Epoch": String(scopeEpoch) };
}

export class ConversationFake {
	readonly entries: WireEntry[] = [];
	readonly turns: WireTurn[] = [];
	/** Every `POST /conversation/turns` body, a repeated `requestId` included. */
	readonly submissions: ConversationTurnRequest[] = [];
	readonly stops: string[] = [];
	/**
	 * The answer whose commit wins the race with a Stop of a running turn: the Stop then reads the turn
	 * as `DONE`, and this answer is stored. Unset, the Stop wins.
	 */
	committedAnswer: string | undefined;
	readonly votes: { entryId: string; vote: ConversationVoteRequest["vote"] | null }[] = [];
	readonly deletes: string[] = [];
	/** The mount accepts a question, as the switch-on gate answers it. */
	canAsk = true;
	/** The mount accepts the whole-conversation delete, as the switch-on gate answers it. */
	canDeleteConversation = true;
	/** How often the whole conversation was deleted. */
	conversationDeletes = 0;
	/** False after a whole delete, until the next question starts a new conversation. */
	private started = true;
	/** The read marker the server keeps for the developer, on every device. */
	lastReadAt: string | undefined;
	scopeEpoch = 0;
	readonly pageSize: number;
	/** The workspace whose conversation this is, or `undefined` for the person's own place. */
	readonly workspaceSlug: string | undefined;
	private ids = 0;

	/** `null` is the person's own place; a default parameter would turn `undefined` into "acme". */
	constructor(workspaceSlug: string | null = "acme", { pageSize = 50 } = {}) {
		this.workspaceSlug = workspaceSlug ?? undefined;
		this.pageSize = pageSize;
	}

	/** The person's own place: no workspace, no threads and no read marker. */
	static personal(options: { pageSize?: number } = {}): ConversationFake {
		return new ConversationFake(null, options);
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
			};
		}
		return entry;
	}

	addTurn(fields: Pick<WireTurn, "status"> & Partial<WireTurn>): WireTurn {
		const turn: WireTurn = {
			id: this.nextId("a"),
			conversationId: MAIN_CONVERSATION_ID,
			requestId: this.nextId("b"),
			surface: "APP",
			createdAt: new Date(BASE_TIME).toISOString(),
			attempt: fields.status === "QUEUED" ? 0 : 1,
			maxAttempts: 2,
			scopeEpoch: 0,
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
			...(this.started ? { id: MAIN_CONVERSATION_ID } : {}),
			canAsk: this.canAsk,
			canDeleteConversation: this.canDeleteConversation,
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
		const base =
			this.workspaceSlug === undefined
				? "*/user/conversation"
				: `*/workspaces/${this.workspaceSlug}/conversation`;
		const own = [
			http.get(base, () => this.read(this.conversation())),
			http.get(`${base}/entries`, ({ request }) =>
				this.read(this.page(this.scope(undefined), beforeOf(request))),
			),
			http.get<{ turnId: string }>(`${base}/turns/:turnId`, ({ params }) => {
				const turn = this.turns.find(({ id }) => id === params.turnId);
				return turn ? HttpResponse.json(turn) : HttpResponse.json({ status: 404 }, { status: 404 });
			}),
		];
		if (this.workspaceSlug === undefined) {
			return [...own, ...this.writes(base)];
		}
		return [
			...own,
			http.put<PathParams, { at: string }>(`${base}/read`, async ({ request }) => {
				const { at } = await request.json();
				// The server keeps the later time.
				if (this.lastReadAt === undefined || at > this.lastReadAt) {
					this.lastReadAt = at;
				}
				return HttpResponse.json({ lastReadAt: this.lastReadAt });
			}),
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
			...this.writes(base),
		];
	}

	/** The writes, the same on both mounts. */
	private writes(base: string) {
		return [
			http.post<PathParams, ConversationTurnRequest>(`${base}/turns`, async ({ request }) => {
				if (!this.canAsk) {
					return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
				}
				const body = await request.json();
				this.submissions.push(body);
				this.started = true;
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
					...(body.pageContext === undefined ? {} : { pageContext: body.pageContext }),
				});
				return HttpResponse.json({ turn, question: stored } satisfies Wire<ConversationSubmission>);
			}),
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
			http.delete<{ entryId: string }>(`${base}/entries/:entryId/vote`, ({ params }) =>
				this.vote(params.entryId, null),
			),
			// The empty state follows. The person's own place goes with its scope, which starts again at
			// 0; a workspace conversation keeps its row, so its scope advances as for any removal.
			http.delete(base, () => {
				if (!this.canDeleteConversation) {
					return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
				}
				this.conversationDeletes += 1;
				this.entries.length = 0;
				this.turns.length = 0;
				this.scopeEpoch = this.workspaceSlug === undefined ? 0 : this.scopeEpoch + 1;
				this.started = false;
				return new HttpResponse(null, { status: 204 });
			}),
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
		return HttpResponse.json(body, { headers: scopeEpochHeader(scopeEpoch) });
	}

	private vote(entryId: string, vote: ConversationVoteRequest["vote"] | null) {
		const entry = this.entries.find(({ id }) => id === entryId);
		if (!entry) {
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}
		this.votes.push({ entryId, vote });
		if (vote === null) {
			delete entry.vote;
		} else {
			entry.vote = vote;
		}
		return HttpResponse.json(entry);
	}
}
