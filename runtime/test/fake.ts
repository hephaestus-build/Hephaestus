// The database of `contract.ts` in memory, for tests. It keeps the rows, checks readers and
// sources, and runs the item protocol. It also plays what Java does without a session:
// tool events, reviews, the sender of saved intents, and wakes.

import type {
	Inbox,
	PersonPicture,
	Picture,
	Together,
} from "#src/mentoring/sessions/together/contract.ts";
import type { Address, Id, Readers, Ref, Source } from "#src/mentoring/sessions/together/forms.ts";
import * as protocol from "./protocol.ts";

/** The tool's truth of an invented workspace: who may open what, and who is on which work. */
export interface Facts {
	workspace: Id;
	members: Id[];
	admins: Id[];
	places: Record<Id, { readers: Id[] }>;
	items: Record<Id, { place: Id; readers: Id[]; people: Id[]; author?: Id; revision: string }>;
	/** A person's earlier work in the open. */
	history: Record<Id, { text: string; sources: Ref[] }[]>;
}
export interface Wake {
	session: Address;
	why: string;
}
type Request<K extends keyof Together> = Together[K]["request"];
type Response<K extends keyof Together> = Together[K]["response"];
interface Evidence {
	item: Id;
	text: string;
	sources: Ref[];
	personal?: Id;
}

const waits = "it waits; news on the item says when that changes";
const kindOf = (address: Address) => address.slice(0, address.indexOf(":"));

/** The person of a personal session's address, `personal:<workspace>/<person>`. */
const personOf = (address: Address) => address.slice(address.indexOf("/") + 1);
const work = (item: Id): Address => `shared:${item}`;
/**
 * A personal session gets a turn for news on an item only when the news is about its person: a result
 * for them, or their reaction. It reads the rest with its next turn.
 */
function concerns(item: protocol.Item, session: Address, news: protocol.News, about?: Id) {
	if (kindOf(session) !== "personal") {
		return true;
	}
	const person = personOf(session);
	const theirs = (problem: Id) => item.problems[problem]?.people.includes(person) === true;
	if (news.what === "completed review") {
		return Object.values(item.entries).some(
			(entry) => entry.person === person && entry.place === "private" && entry.state === "planned",
		);
	}
	return (
		about === person ||
		news.touches.some((touch) => touch.startsWith("problem:") && theirs(touch.slice(8)))
	);
}

export class Database {
	readonly items = new Map<Id, protocol.Item>();
	/** What the tool holds: the comments that were sent, by the key of their intent. */
	readonly comments: {
		item: Id;
		key: string;
		kind: protocol.Intent["kind"];
		action: unknown;
		text?: string;
	}[] = [];
	wakes: Wake[] = [];
	/** How each person wants feedback, in their own words. */
	readonly preferences = new Map<Id, string>();
	/** What the tool does with the next texts: it takes them, refuses them, or nobody learns it. */
	tool: "takes" | "refuses" | "silent" = "takes";
	/** `false` leaves saved intents with the sender until `flush()`. */
	sendsAtOnce = true;

	private readonly evidence = new Map<Id, Evidence>();
	private readonly follows = new Map<string, Set<Address>>();
	private readonly newsRead = new Map<string, number>();
	private readonly actions = new Map<string, Pick<Request<"say">, "item" | "action" | "text">>();
	private readonly reactions = new Map<string, string>();
	private readonly gone = new Set<Address>();

	readonly facts: Facts;

	constructor(facts: Facts) {
		this.facts = facts;
		for (const [id, item] of Object.entries(facts.items)) {
			this.items.set(id, protocol.newItem(facts.workspace, work(id), item.revision));
			this.followers(`item:${id}`).add(work(id));
			for (const person of item.people) {
				this.followers(`item:${id}`).add(this.personal(person));
			}
		}
	}

	/** One operation of the contract. */
	call<K extends keyof Together>(op: K, request: Request<K>): Response<K> {
		const run: { [O in keyof Together]: (request: Request<O>) => Response<O> } = {
			inbox: (r) => this.inbox(r),
			read: (r) => this.read(r),
			// No text of this fake names one message as a source, only its whole conversation.
			removed: () => ({ ok: true }),
			quiet: (r) => this.quiet(r),
			person: (r) => this.person(r),
			look: (r) => this.look(r),
			take: (r) => this.take(r),
			spoken: (r) => this.spoken(r),
			leave: (r) => protocol.leave(this.item(r.item), r.by, r.entry, r.reason, r.because),
			say: (r) => this.say(r),
		};
		return run[op](request);
	}

	// Who may open what.

	personal(person: Id): Address {
		return `personal:${this.facts.workspace}/${person}`;
	}
	people(readers: Readers): Id[] {
		if ("people" in readers) {
			return readers.people;
		}
		if ("item" in readers) {
			return this.facts.items[readers.item]?.readers ?? [];
		}
		if ("place" in readers) {
			return this.facts.places[readers.place]?.readers ?? [];
		}
		return readers.admins === true ? this.facts.admins : this.facts.members;
	}
	/** Unknown is no. */
	opens(person: Id, source: Source): boolean {
		if ("readers" in source) {
			return this.people(source.readers).includes(person);
		}
		switch (source.kind) {
			case "item": {
				return this.people({ item: source.id }).includes(person);
			}
			case "place": {
				return this.people({ place: source.id }).includes(person);
			}
			case "workspace": {
				return this.facts.members.includes(person);
			}
			case "problem": {
				const evidence = this.evidence.get(source.id);
				return evidence !== undefined && evidence.personal === undefined
					? this.people({ item: evidence.item }).includes(person)
					: evidence?.personal === person;
			}
			case "person": {
				return true;
			}
			default: {
				return false;
			}
		}
	}

	// What Java does without a session.

	reviewStarted(item: Id, id: string) {
		this.news(item, protocol.reviewStarted(this.item(item), id));
	}
	reviewCompleted(
		item: Id,
		id: string,
		revision: string,
		results: {
			problem: Id;
			people: Id[];
			state: "open" | "repaired";
			text: string;
			personal?: true;
			serious?: true;
			where?: protocol.Where[];
			names?: string[];
		}[],
	) {
		for (const result of results) {
			if (!this.evidence.has(result.problem)) {
				this.evidence.set(result.problem, {
					item,
					text: result.text,
					sources: [{ kind: "item", id: item }],
					...(result.personal === true && result.people[0] !== undefined
						? { personal: result.people[0] }
						: {}),
				});
			}
		}
		const before = this.item(item).n;
		const placed = results.map((result) => {
			const { where, names } = protocol.placeOf(result.text);
			return {
				...(where.length > 0 ? { where } : {}),
				...(names.length > 0 ? { names } : {}),
				...result,
			};
		});
		protocol.reviewCompleted(this.item(item), id, revision, placed);
		this.news(item, before + 1);
	}
	push(item: Id, id: string, revision: string) {
		this.news(item, protocol.push(this.item(item), id, revision));
	}
	reply(item: Id, id: string, thread: string, entry?: string, text?: string) {
		if (entry !== undefined && text !== undefined) {
			this.reactions.set(`${item}|${entry}`, text);
		}
		const about = entry === undefined ? undefined : this.item(item).entries[entry]?.person;
		this.news(item, protocol.reply(this.item(item), id, thread), about);
	}
	resultChanged(item: Id, id: string, problem: Id, outcome: "confirmed" | "changed" | "withdrawn") {
		this.news(item, protocol.resultChanged(this.item(item), id, problem, outcome));
	}
	/** A session ended or failed for good. Nothing of it stays open without a name on it. */
	sessionEnded(address: Address) {
		this.gone.add(address);
		for (const [id, item] of this.items) {
			if (
				kindOf(address) === "personal" &&
				this.facts.items[id]?.people.includes(personOf(address)) === true
			) {
				this.news(id, protocol.ended(item, address));
			}
		}
	}
	erase(person: Id) {
		const personal = this.personal(person);
		for (const key of this.reactions.keys()) {
			if (key.split("|")[2] === person) {
				this.reactions.delete(key);
			}
		}
		this.sessionEnded(personal);
	}
	/** The sender of saved intents: ask the door again, reach the tool, record the receipt. */
	flush() {
		for (const [id, item] of this.items) {
			for (const intent of Object.values(item.intents)) {
				if (intent.state === "saved" && protocol.attempt(item, intent.key).go) {
					if (this.tool === "refuses") {
						this.news(id, protocol.failed(item, intent.key, "403, the app may not write here"));
						continue;
					}
					if (this.tool === "silent") {
						this.news(id, protocol.uncertain(item, intent.key));
						continue;
					}
					const saved = this.actions.get(intent.key);
					this.comments.push({
						item: id,
						key: intent.key,
						kind: intent.kind,
						action: saved?.action,
						text: saved?.text,
					});
					this.news(id, protocol.receipt(item, intent.key, `native-${intent.key}`));
				}
			}
		}
	}
	// Whether a wake waits that nobody took.
	get wakesWait() {
		return this.wakes.length > 0;
	}
	takeWakes() {
		const { wakes } = this;
		this.wakes = [];
		return wakes;
	}

	// The contract.

	private inbox({ session }: Request<"inbox">): Inbox {
		const news = [...this.items].flatMap(([id, item]) => {
			if (!this.followers(`item:${id}`).has(session)) {
				return [];
			}
			const unread = protocol.since(item, session, this.newsRead.get(`${session}|${id}`) ?? 0);
			return unread.length === 0
				? []
				: [{ item: id, n: item.n, revision: item.revision, news: unread }];
		});
		return {
			news,
		};
	}
	private read({ session, items }: Request<"read">) {
		for (const { item, n } of items) {
			const key = `${session}|${item}`;
			this.newsRead.set(key, Math.max(n, this.newsRead.get(key) ?? 0));
		}
		return { ok: true } as const;
	}

	private quiet({ key, personal, until }: Request<"quiet">) {
		this.quietFor(key, personal, personOf(personal), until);
		return { ok: true } as const;
	}
	/** The time has come. Java's clock calls it. */
	quietEnds(person: Id, key: string) {
		this.quietFor(key, "the clock", person);
	}
	private quietFor(key: string, by: string, person: Id, until?: string) {
		for (const [id, item] of this.items) {
			const before = item.n;
			protocol.quiet(item, key, by, person, until);
			this.news(id, before + 1);
		}
	}
	/** What a person was asked or told on other work that these readers may open, newest first. */
	private askedElsewhere(person: Id, here: Id, readers: Id[]) {
		return this.comments
			.filter((comment) => comment.item !== here)
			.flatMap((comment) => {
				const intent = this.items.get(comment.item)?.intents[comment.key];
				const entry = intent?.covers.find((key) => key.split("|")[1] === person);
				const { text } = comment;
				if (entry === undefined || text === undefined) {
					return [];
				}
				const answer = this.reactions.get(`${comment.item}|${entry}`);
				const sources: Ref[] = [{ kind: "item", id: comment.item }];
				return readers.every((reader) => sources.every((source) => this.opens(reader, source)))
					? [{ text, sources, ...(answer === undefined ? {} : { answer }) }]
					: [];
			})
			.toReversed();
	}
	private person({ item: id, person }: Request<"person">): PersonPicture {
		const item = this.item(id);
		const readers = this.people({ item: id });
		const entries = Object.entries(item.entries).filter(([, entry]) => entry.person === person);
		return {
			person,
			asked: this.askedElsewhere(person, id, readers),
			said: entries
				.filter(([, entry]) => entry.state === "said" || entry.state === "saying")
				.filter(([, entry]) => entry.place === "work")
				.map(([key, entry]) => ({
					problem: entry.problem,
					state: entry.state,
					...(this.reactions.has(`${id}|${key}`)
						? { reaction: this.reactions.get(`${id}|${key}`) ?? "" }
						: {}),
				})),
			history: (this.facts.history[person] ?? []).filter((one) =>
				readers.every((reader) => one.sources.every((source) => this.opens(reader, source))),
			),
		};
	}
	look({ session, matter }: Request<"look">): Picture {
		const preferences = (this.facts.items[matter.id]?.people ?? []).flatMap((person) => {
			const words = this.preferences.get(person);
			return words === undefined ? [] : [{ person, words }];
		});
		const picture: Picture = {
			matter,
			...(session === work(matter.id) && preferences.length > 0 ? { preferences } : {}),
		};
		const item = matter.kind === "item" ? this.items.get(matter.id) : undefined;
		if (item !== undefined) {
			const viewer = kindOf(session) === "personal" ? personOf(session) : "";
			picture.item = {
				n: item.n,
				revision: item.revision,
				problems: Object.values(item.problems).filter(
					(problem) => problem.personal !== true || problem.people.includes(viewer),
				),
				entries: Object.entries(item.entries)
					.filter(([, entry]) => entry.place === "work" || entry.person === viewer)
					.map(([key, entry]) => ({
						key,
						...entry,
						...(session === work(matter.id) &&
						entry.place === "work" &&
						entry.state === "planned" &&
						protocol.waitsForQuiet(item, entry)
							? { blocked: waits }
							: {}),
					})),
			};
		}
		return picture;
	}

	private followers(subject: string) {
		const sessions = this.follows.get(subject) ?? new Set<Address>();
		this.follows.set(subject, sessions);
		return sessions;
	}
	private item(id: Id) {
		const item = this.items.get(id);
		if (item === undefined) {
			throw new Error(`Unknown item ${id}`);
		}
		return item;
	}
	private take(request: Request<"take">): Response<"take"> {
		const item = this.item(request.item);
		const before = item.n;
		const answer = protocol.take(
			item,
			request.personal,
			request.token,
			request.entries,
			request.asked,
		);
		if (!answer.ok) {
			return answer;
		}
		this.news(request.item, before + 1);
		return {
			ok: true,
			n: answer.n,
			takeBack: answer.takeBack,
			evidence: request.entries.flatMap((entry) => {
				const problem = item.problems[item.entries[entry]?.problem ?? ""];
				const evidence = problem === undefined ? undefined : this.evidence.get(problem.id);
				return problem === undefined || evidence === undefined
					? []
					: [{ entry, problem, text: evidence.text, sources: evidence.sources }];
			}),
		};
	}
	private spoken(request: Request<"spoken">): Response<"spoken"> {
		const before = this.item(request.item).n;
		const n = protocol.spoken(
			this.item(request.item),
			request.personal,
			request.token,
			request.outcome === "said" ? request.text : undefined,
		);
		this.news(request.item, before + 1);
		return { n };
	}
	private say(request: Request<"say">): Response<"say"> {
		const item = this.item(request.item);
		const before = item.n;
		const answer = protocol.send(item, request);
		if (!answer.ok) {
			return answer.reason === "quiet" ? { ...answer, reason: "notAllowed", why: waits } : answer;
		}
		if (!this.actions.has(request.key)) {
			this.actions.set(request.key, {
				item: request.item,
				action: request.action,
				text: request.text,
			});
		}
		this.news(request.item, before + 1);
		if (this.sendsAtOnce) {
			this.flush();
		}
		return { ok: true, n: item.n, intent: answer.intent };
	}

	settle({
		item: id,
		key,
		person,
		sent,
	}: {
		item: Id;
		key: string;
		person: Id;
		sent: boolean;
	}): { ok: true; n: number } | protocol.Refusal {
		const item = this.item(id);
		const decides = person === this.facts.items[id]?.author || this.facts.admins.includes(person);
		if (!decides || !this.people({ item: id }).includes(person)) {
			return { ok: false, reason: "notYours", n: item.n, news: [] };
		}
		const before = item.n;
		const n = protocol.settle(item, key, sent);
		this.news(id, before + 1);
		return { ok: true, n };
	}

	private wake(session: Address, urgency: "next" | "whenThere", why: string) {
		if (urgency !== "whenThere" && !this.gone.has(session)) {
			this.wakes.push({ session, why });
		}
	}
	/** News on an item reaches the sessions that follow it. What can stop a send wakes them. */
	private news(id: Id, from: number, about?: Id) {
		const item = this.item(id);
		for (const one of item.news.filter((news) => news.n >= from)) {
			const told = one.what === "completed review" || one.stops !== "never" ? "next" : "whenThere";
			for (const session of this.followers(`item:${id}`)) {
				if (session !== one.by && concerns(item, session, one, about)) {
					this.wake(session, told, `${id} ${one.what}`);
				}
			}
		}
	}
}
