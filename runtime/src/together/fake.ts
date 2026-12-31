// The database of `contract.ts` in memory, for tests. It keeps the rows, checks readers and
// sources, and runs the item protocol. It also plays what Java does without a session:
// tool events, reviews, the sender of saved intents, and wakes.

import type { Cause } from "#src/contract/review.ts";

import type { Draft, Inbox, PersonPicture, Picture, Together } from "./contract.ts";
import type {
	Address,
	Allowance,
	Briefing,
	Delivery,
	Id,
	JointConversation,
	Knows,
	Message,
	Point,
	Proposal,
	Readers,
	Ref,
	Role,
	Source,
	Task,
	Urgency,
} from "./forms.ts";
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

const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);
const sorted = (list: readonly string[]) => [...list].toSorted();
const keyOf = (ref: Ref) => `${ref.kind}:${ref.id}`;
const kindOf = (address: Address) => address.slice(0, address.indexOf(":"));
const subjectOf = (address: Address) => address.slice(address.indexOf(":") + 1);
/** The person of a Mentor's address, `mentor:<workspace>/<person>`. */
const personOf = (address: Address) => address.slice(address.indexOf("/") + 1);
const work = (item: Id): Address => `work:${item}`;
/** The first cause of a chain. */
const rootOf = ({ root, id }: Cause) => root ?? id;
const digest = (points: Omit<Point, "id">[]) =>
	JSON.stringify(points.map((point) => [point.about, point.when, point.text]));
const done = (state: Delivery["state"]) => state !== "waiting" && state !== "read";

/** The circles of readers of a session, the widest first. */
function circles(address: Address): Readers[] {
	const subject = subjectOf(address);
	switch (kindOf(address)) {
		case "mentor": {
			return [{ people: [personOf(address)] }];
		}
		case "work": {
			return [{ item: subject }];
		}
		case "place": {
			return [{ place: subject }];
		}
		default: {
			return [{ workspace: subject }, { workspace: subject, admins: true }];
		}
	}
}

const sourcesOfPoint = (point: Omit<Point, "id">, first: Source): Source[] => [
	first,
	...point.sources,
];

/**
 * A Mentor gets a turn for news on an item only when the news is about its person: a result
 * for them, or their reaction. It reads the rest with its next turn.
 */
function concerns(item: protocol.Item, session: Address, news: protocol.News, about?: Id) {
	if (kindOf(session) !== "mentor") {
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
		news.touches.some((touch) => touch.startsWith("result:") && theirs(touch.slice(7)))
	);
}

export class Database {
	readonly items = new Map<Id, protocol.Item>();
	readonly messages = new Map<Id, Message>();
	readonly deliveries: (Delivery & { circle?: Readers })[] = [];
	readonly briefings = new Map<string, Briefing>();
	readonly allowances: Allowance[] = [];
	readonly proposals = new Map<Id, Proposal>();
	readonly tasks = new Map<Id, Task>();
	readonly conversations = new Map<Id, JointConversation>();
	readonly knows: Knows[] = [];
	/** What the tool holds: the comments that were sent, by the key of their intent. */
	readonly comments: { item: Id; key: string; kind: protocol.Intent["kind"]; action: unknown }[] =
		[];
	wakes: Wake[] = [];
	/** What the tool does with the next texts: it takes them, refuses them, or nobody learns it. */
	tool: "takes" | "refuses" | "silent" = "takes";
	/** `false` leaves saved intents with the sender until `flush()`. */
	sendsAtOnce = true;

	private readonly evidence = new Map<Id, Evidence>();
	private readonly follows = new Map<string, Set<Address>>();
	private readonly acknowledged = new Set<string>();
	private readonly newsRead = new Map<string, number>();
	private readonly sent = new Map<string, Response<"send">>();
	private readonly actions = new Map<
		string,
		{ item: Id; action: Request<"say">["action"]; briefings: Id[] }
	>();
	private readonly reactions = new Map<string, string>();
	private readonly gone = new Set<Address>();
	private tick = 0;

	readonly facts: Facts;

	constructor(facts: Facts) {
		this.facts = facts;
		for (const [id, item] of Object.entries(facts.items)) {
			this.items.set(id, protocol.newItem(facts.workspace, work(id), item.revision));
			this.followers(`item:${id}`).add(work(id));
			for (const person of item.people) {
				this.followers(`item:${id}`).add(this.mentor(person));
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
			send: (r) => this.sendOnce(r),
			end: (r) => this.end(r),
			brief: (r) => this.brief(r),
			release: (r) => this.release(r),
			quiet: (r) => this.quiet(r),
			person: (r) => this.person(r),
			look: (r) => this.look(r.session, r.matter),
			start: (r) => this.start(r),
			task: (r) => this.task(r),
			follow: (r) => this.follow(r),
			know: (r) => this.know(r),
			whoKnows: (r) => this.whoKnows(r),
			open: (r) => this.open(r),
			close: (r) => this.close(r),
			advise: (r) => this.advise(r),
			take: (r) => this.take(r),
			spoken: (r) => this.spoken(r),
			leave: (r) => protocol.leave(this.item(r.item), r.by, r.entry, r.reason, r.because),
			say: (r) => this.say(r),
			settle: (r) => this.settleIntent(r),
		};
		return run[op](request);
	}

	// Who may open what.

	mentor(person: Id): Address {
		return `mentor:${this.facts.workspace}/${person}`;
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
			// A person's own release of their words, or an allowance that released this text.
			case "person":
			case "allowance": {
				return true;
			}
			default: {
				return false;
			}
		}
	}
	/** The widest circle of a session whose readers may all open the sources. */
	reach(to: Address, sources: Source[]): Readers | undefined {
		return circles(to).find((circle) =>
			this.people(circle).every((person) => sources.every((source) => this.opens(person, source))),
		);
	}
	resolve(role: Role): Address[] {
		const items =
			role.of.kind === "item"
				? [role.of.id]
				: Object.entries(this.facts.items)
						.filter(([, item]) => role.of.kind === "workspace" || item.place === role.of.id)
						.map(([id]) => id);
		const mentors = items.flatMap((id) =>
			(this.facts.items[id]?.people ?? []).map((person) => this.mentor(person)),
		);
		if (role.role === "mentors") {
			return [...new Set(mentors)];
		}
		const works = role.of.kind === "item" ? [] : items.map(work);
		return role.role === "work" ? works : [...new Set([...works, ...mentors])];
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
	/** Something happened that open messages were waiting for: "until merged". */
	happened(event: string, on: Ref) {
		for (const delivery of this.deliveries) {
			const until = this.messages.get(delivery.message)?.until;
			if (
				!done(delivery.state) &&
				typeof until === "object" &&
				until.event === event &&
				same(until.on, on)
			) {
				this.settle(delivery, "closed", `${event} happened`);
			}
		}
	}
	/** A session ended or failed for good. Nothing of it stays open without a name on it. */
	sessionEnded(address: Address) {
		this.gone.add(address);
		for (const delivery of this.deliveries) {
			if (delivery.to === address && !done(delivery.state)) {
				this.settle(delivery, "impossible", "the receiver has ended");
			} else if (this.messages.get(delivery.message)?.from === address && !done(delivery.state)) {
				this.settle(delivery, "closed", "the sender has ended");
			}
		}
		for (const task of this.tasks.values()) {
			if (task.owner !== address || task.state === "done" || task.state === "stopped") {
				continue;
			}
			task.version += 1;
			if (task.givenBy === undefined) {
				task.state = "failed";
				task.waitsFor = "its owner ended";
			} else {
				task.owner = task.givenBy;
				task.state = "givenBack";
				this.wake(task.givenBy, "next", `task ${task.id} returned`);
			}
		}
		for (const [id, item] of this.items) {
			if (
				kindOf(address) === "mentor" &&
				this.facts.items[id]?.people.includes(personOf(address)) === true
			) {
				this.news(id, protocol.ended(item, address));
			}
		}
	}
	/**
	 * Erasure of a person: their briefings end in every session, and no row keeps their words,
	 * also not an ended briefing, a proposal or the question that an answer quotes.
	 */
	erase(person: Id) {
		const mentor = this.mentor(person);
		const about = (point: Omit<Point, "id">) =>
			"person" in point.about && point.about.person === person;
		for (const briefing of this.briefings.values()) {
			if (briefing.from === mentor && briefing.ended === undefined) {
				this.endBriefing(briefing, "person left");
			}
			briefing.points = briefing.points.filter(
				(point) => briefing.from !== mentor && !about(point),
			);
		}
		for (const [id, proposal] of this.proposals) {
			if (proposal.person === person || proposal.briefing.points.some(about)) {
				this.proposals.delete(id);
			}
		}
		const erased = new Set<Id>();
		for (const message of this.messages.values()) {
			if (message.for === person || message.from === mentor) {
				message.text = "";
				erased.add(message.id);
			}
		}
		for (const message of this.messages.values()) {
			if (message.answers !== undefined && erased.has(message.answers.message)) {
				message.answers.question = "";
			}
		}
		for (const key of this.reactions.keys()) {
			if (key.split("|")[2] === person) {
				this.reactions.delete(key);
			}
		}
		this.sessionEnded(mentor);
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
		const waiting = this.deliveries.filter((one) => one.to === session && one.state === "waiting");
		const ends = this.deliveries.filter(
			(one) =>
				one.state !== "waiting" &&
				this.messages.get(one.message)?.from === session &&
				!this.acknowledged.has(`${session}|${one.message}|${one.to}|${one.state}`),
		);
		const tasks = [...this.tasks.values()].filter(
			(task) =>
				(task.owner === session && task.state !== "done" && task.state !== "stopped") ||
				task.offered?.to === session ||
				(task.givenBy === session &&
					(task.state === "done" || task.state === "failed") &&
					!this.acknowledged.has(`${session}|${task.id}|${String(task.version)}`)),
		);
		const news = [...this.items].flatMap(([id, item]) => {
			if (!this.followers(`item:${id}`).has(session)) {
				return [];
			}
			const unread = protocol.since(item, session, this.newsRead.get(`${session}|${id}`) ?? 0);
			return unread.length === 0
				? []
				: [{ item: id, n: item.n, revision: item.revision, news: unread }];
		});
		const briefings = [...this.briefings.values()].filter(
			(one) =>
				this.receivers(one.to).includes(session) &&
				!this.acknowledged.has(
					`${session}|${one.id}|${String(one.version)}|${String(one.ended?.why)}`,
				),
		);
		const owed = this.deliveries
			.filter((one) => one.to === session && one.state === "read")
			.flatMap((one) => this.messages.get(one.message) ?? [])
			.filter((message) => message.expects !== "nothing");
		const proposals = [...this.proposals.values()].filter(
			(one) =>
				one.briefing.from === session &&
				one.person !== "" &&
				(one.state === "released" || one.state === "declined") &&
				!this.acknowledged.has(`${session}|${one.id}`),
		);
		return {
			proposals,
			messages: waiting.flatMap((one) => this.messages.get(one.message) ?? []),
			owed,
			ends: ends.map(({ circle: _circle, ...delivery }) => delivery),
			tasks: tasks.map((task) => this.taskFor(session, task)),
			news,
			briefings: briefings.map((one) => ({
				...one,
				points: one.points.filter((point) => this.reach(session, point.sources) !== undefined),
			})),
		};
	}
	private read({ session, messages, items }: Request<"read">) {
		for (const id of messages) {
			for (const delivery of this.deliveries) {
				if (delivery.message !== id) {
					continue;
				}
				if (delivery.to === session && delivery.state === "waiting") {
					delivery.state = "read";
					this.informSender(delivery);
				} else if (this.messages.get(id)?.from === session) {
					this.acknowledged.add(`${session}|${id}|${delivery.to}|${delivery.state}`);
				}
			}
			const task = this.tasks.get(id);
			if (task !== undefined) {
				this.acknowledged.add(`${session}|${id}|${String(task.version)}`);
			}
			if (this.proposals.get(id)?.briefing.from === session) {
				this.acknowledged.add(`${session}|${id}`);
			}
			for (const briefing of this.briefings.values()) {
				if (briefing.id === id) {
					this.acknowledged.add(
						`${session}|${id}|${String(briefing.version)}|${String(briefing.ended?.why)}`,
					);
				}
			}
		}
		for (const { item, n } of items) {
			const key = `${session}|${item}`;
			this.newsRead.set(key, Math.max(n, this.newsRead.get(key) ?? 0));
		}
		return { ok: true } as const;
	}

	/** The same key a second time returns the first answer. */
	private sendOnce(request: Request<"send">) {
		const answer = this.sent.get(request.key) ?? this.send(request);
		this.sent.set(request.key, answer);
		return answer;
	}
	private send({ from, conversation, message }: Request<"send">): Response<"send"> {
		const joint =
			message.conversation === undefined ? undefined : this.conversations.get(message.conversation);
		const answered = message.answers === undefined ? undefined : this.messages.get(message.answers);
		if (message.answers !== undefined && answered?.to.includes(from) !== true) {
			return { ok: false, reason: "invalid", detail: "no such message for this session" };
		}
		// An answer with no receiver goes to the asker.
		const named = this.receiversOf(from, message, joint);
		const to = named.length === 0 && answered !== undefined ? [answered.from] : named;
		if (to.length === 0) {
			return { ok: false, reason: "invalid", detail: "nobody to send to" };
		}
		const sources = this.sourcesOf(from, conversation, message);
		if (this.loops(from, to, message, sources)) {
			return {
				ok: false,
				reason: "loop",
				detail: "the same question between the same sessions with nothing new",
			};
		}
		this.tick += 1;
		const id = `message-${String(this.tick)}`;
		const { answers: _answers, ...rest } = message;
		const stored: Message = { ...rest, id, from, to, sources, at: String(this.tick) };
		if (answered !== undefined) {
			stored.answers = { message: answered.id, question: answered.text };
		}
		const role = message.to.find((one) => typeof one !== "string");
		if (role !== undefined) {
			stored.role = role;
		}
		this.messages.set(id, stored);
		this.supersede(stored);
		for (const receiver of to) {
			const circle =
				joint === undefined ? this.reach(receiver, sources) : this.jointReaders(joint, sources);
			this.deliver(id, receiver, circle, message.urgency);
		}
		// An answer that does not reach the asker leaves the question open.
		const reached = this.deliveries.some(
			(one) => one.message === id && one.to === answered?.from && one.state !== "impossible",
		);
		if (answered !== undefined && reached) {
			for (const delivery of this.deliveries) {
				if (delivery.message === answered.id && delivery.to === from && !done(delivery.state)) {
					this.settle(delivery, "answered");
				}
			}
		}
		return {
			ok: true,
			id,
			deliveries: this.deliveries
				.filter((one) => one.message === id)
				.map(({ circle: _circle, ...one }) => one),
			pictures: message.matters.map((matter) => this.look(from, matter)),
		};
	}
	private deliver(message: Id, to: Address, circle: Readers | undefined, urgency: Urgency) {
		const delivery: Delivery & { circle?: Readers } = { message, to, state: "waiting" };
		if (this.gone.has(to)) {
			delivery.state = "impossible";
			delivery.reason = "the receiver has ended";
		} else if (circle === undefined) {
			delivery.state = "impossible";
			delivery.reason = "a reader of the receiver may not open a source of this text";
		} else {
			delivery.circle = circle;
			this.wake(to, urgency, message);
		}
		this.deliveries.push(delivery);
	}
	private receiversOf(from: Address, message: Draft, joint: JointConversation | undefined) {
		const named =
			joint === undefined
				? message.to.flatMap((one) => (typeof one === "string" ? [one] : this.resolve(one)))
				: joint.members.flatMap((member) =>
						typeof member === "string" ? [member] : [this.mentor(member.person)],
					);
		return [...new Set(named)].filter((address) => address !== from);
	}
	/**
	 * A text has the conversation it was written in as a source, whatever it declares. The one
	 * exception is what a person asks their own Mentor to pass on in their name: the cause is
	 * that person's turn.
	 */
	private sourcesOf(from: Address, conversation: Source, message: Draft): Source[] {
		const own =
			message.for !== undefined &&
			message.cause.source === "person" &&
			from === this.mentor(message.for) &&
			"readers" in conversation &&
			same(this.people(conversation.readers), [message.for]);
		return [own ? { kind: "person", id: message.for ?? "" } : conversation, ...message.sources];
	}
	private jointReaders(joint: JointConversation, sources: Source[]): Readers | undefined {
		const people = joint.members.flatMap((member) => {
			if (typeof member !== "string") {
				return [member.person];
			}
			return kindOf(member) === "mentor" ? [personOf(member)] : [];
		});
		const readers = { people: people.length > 0 ? people : this.facts.admins };
		const all = readers.people.every((person) =>
			sources.every((source) => this.opens(person, source)),
		);
		return all ? readers : undefined;
	}
	private loops(from: Address, to: Address[], message: Draft, sources: Source[]) {
		return [...this.messages.values()].some(
			(earlier) =>
				earlier.from === from &&
				rootOf(earlier.cause) === rootOf(message.cause) &&
				earlier.cause.id !== message.cause.id &&
				earlier.expects === message.expects &&
				message.expects !== "nothing" &&
				same(sorted(earlier.to), sorted(to)) &&
				same(earlier.matters, message.matters) &&
				same(earlier.sources, sources) &&
				same(earlier.madeOn, message.madeOn),
		);
	}
	/** A newer message replaces an unread older one. A notice replaces the notice before it on the same matter. */
	private supersede(message: Message) {
		for (const delivery of this.deliveries) {
			const older = this.messages.get(delivery.message);
			if (older === undefined || older.from !== message.from || delivery.state !== "waiting") {
				continue;
			}
			const notice =
				message.expects === "nothing" &&
				older.expects === "nothing" &&
				older.conversation === message.conversation &&
				same(older.matters, message.matters) &&
				message.to.includes(delivery.to);
			if (older.id === message.replaces || notice) {
				this.settle(delivery, "replaced", message.id);
			}
		}
	}
	private settle(delivery: Delivery, state: Delivery["state"], reason?: string) {
		delivery.state = state;
		if (reason !== undefined) {
			delivery.reason = reason;
		}
		this.tick += 1;
		delivery.at = String(this.tick);
		this.informSender(delivery);
	}
	/** The sender learns each end. Only an end that it waits for wakes it. */
	private informSender(delivery: Delivery) {
		const message = this.messages.get(delivery.message);
		if (message === undefined) {
			return;
		}
		const waits = message.expects !== "nothing" && delivery.state !== "read";
		this.wake(message.from, waits ? "next" : "whenThere", `${delivery.message} ${delivery.state}`);
	}
	private end({ session, message, reason }: Request<"end">) {
		for (const delivery of this.deliveries) {
			if (delivery.message === message && delivery.to === session && !done(delivery.state)) {
				this.settle(delivery, "declined", reason);
			}
		}
		return { ok: true } as const;
	}

	private receivers(to: Address | Role) {
		return typeof to === "string" ? [to] : this.resolve(to);
	}
	private brief({ from, to, conversation, points }: Request<"brief">): Response<"brief"> {
		const forOne = (source: Source) =>
			source.kind === "problem" && this.evidence.get(source.id)?.personal !== undefined;
		if (points.some((point) => point.sources.some(forOne))) {
			return { ok: false, reason: "personal" };
		}
		const key = `${from}|${JSON.stringify(to)}`;
		const id = this.briefings.get(key)?.id ?? `briefing-${String(this.briefings.size + 1)}`;
		const receivers = this.receivers(to);
		let first = conversation;
		let allowance: Allowance | undefined;
		// Only the person of a private conversation can let its words out. What else a point
		// rests on is checked for each receiver when the point is handed over.
		if (!receivers.every((receiver) => this.reach(receiver, [conversation]) !== undefined)) {
			const person = "readers" in conversation ? this.people(conversation.readers) : [];
			const owner = person.length === 1 ? person[0] : undefined;
			allowance = this.allowances.find(
				(one) =>
					one.person === owner &&
					one.ended === undefined &&
					same(one.to, to) &&
					(one.scope === "always" || one.digest === digest(points)),
			);
			if (allowance === undefined || owner === undefined) {
				const asked = [...this.proposals.values()].filter(
					(one) => one.state === "asked" && one.briefing.from === from && same(one.briefing.to, to),
				);
				const again = asked.find((one) => digest(one.briefing.points) === digest(points));
				if (again !== undefined) {
					return { ok: false, reason: "notReleased", proposal: again };
				}
				// The person sees one question for each receiver: the newest words.
				for (const older of asked) {
					older.state = "replaced";
				}
				const proposal: Proposal = {
					id: `proposal-${String(this.proposals.size + 1)}`,
					person: owner ?? "",
					briefing: {
						id,
						from,
						to,
						points: points.map((point, index) => ({ ...point, id: `${id}.${String(index)}` })),
					},
					readers: circles(this.receivers(to)[0] ?? from)[0] ?? { people: [] },
					state: owner === undefined ? "declined" : "asked",
				};
				this.proposals.set(proposal.id, proposal);
				return { ok: false, reason: "notReleased", proposal };
			}
			first = { kind: "allowance", id: allowance.id };
			if (allowance.scope === "once") {
				allowance.ended = String(this.tick);
			}
		}
		const version = (this.briefings.get(key)?.version ?? 0) + 1;
		const briefing: Briefing = {
			id,
			from,
			to,
			version,
			points: points.map((point, index) => ({
				...point,
				id: `${id}.${String(version)}.${String(index)}`,
				sources: sourcesOfPoint(point, first),
			})),
			...(allowance === undefined ? {} : { allowance: allowance.id }),
		};
		const before = this.briefings.get(key);
		this.briefings.set(key, briefing);
		this.briefingNews(briefing, before);
		const withheld = receivers.flatMap((receiver) =>
			briefing.points
				.filter((point) => this.reach(receiver, point.sources) === undefined)
				.map((point) => ({ point: point.id, from: receiver })),
		);
		return { ok: true, briefing, withheld };
	}
	/** A changed briefing is news on each item it reaches. */
	private briefingNews(briefing: Briefing, before?: Briefing) {
		const people = new Set(
			[...briefing.points, ...(before?.points ?? [])].map((point) =>
				"person" in point.about ? point.about.person : undefined,
			),
		);
		for (const receiver of this.receivers(briefing.to)) {
			const item = kindOf(receiver) === "work" ? this.items.get(subjectOf(receiver)) : undefined;
			if (item === undefined) {
				continue;
			}
			for (const person of people) {
				const id = `${briefing.id}:${String(briefing.version)}:${String(briefing.ended?.why)}:${String(person)}`;
				this.news(subjectOf(receiver), protocol.briefingChanged(item, id, briefing.from, person));
			}
		}
	}
	private endBriefing(briefing: Briefing, why: NonNullable<Briefing["ended"]>["why"]) {
		this.tick += 1;
		briefing.ended = { at: String(this.tick), why };
		this.briefingNews(briefing);
		return [...this.actions]
			.filter(([, action]) => action.briefings.includes(briefing.id))
			.map(([key]) => key);
	}
	private release(request: Request<"release">): Response<"release"> {
		if ("end" in request) {
			const briefing = [...this.briefings.values()].find((one) => one.id === request.end);
			const owns =
				briefing !== undefined &&
				(briefing.from === this.mentor(request.person) ||
					briefing.points.some(
						(point) => "person" in point.about && point.about.person === request.person,
					));
			return { ok: true, written: owns ? this.endBriefing(briefing, "person") : [] };
		}
		const proposal = this.proposals.get(request.proposal);
		if (proposal?.person !== request.person || proposal.state !== "asked") {
			return { ok: true, written: [] };
		}
		if (request.answer === "no") {
			proposal.state = "declined";
			return { ok: true, written: [] };
		}
		proposal.state = "released";
		proposal.scope = request.answer;
		const points = proposal.briefing.points.map(({ id: _id, ...point }) => point);
		this.allowances.push({
			id: `allowance-${String(this.allowances.length + 1)}`,
			person: request.person,
			scope: request.answer,
			to: proposal.briefing.to,
			...(request.answer === "always" ? {} : { digest: digest(points) }),
		});
		this.brief({
			from: proposal.briefing.from,
			to: proposal.briefing.to,
			conversation: { kind: "conversation", id: "private", readers: { people: [request.person] } },
			points,
		});
		return { ok: true, written: [] };
	}
	/** The current points for a session. With a person: those about them, and those about no one person. */
	points(session: Address, person?: Id): Point[] {
		return [...this.briefings.values()]
			.filter((one) => one.ended === undefined && this.receivers(one.to).includes(session))
			.flatMap((one) => one.points)
			.filter((point) => this.reach(session, point.sources) !== undefined)
			.filter(
				(point) =>
					person === undefined || !("person" in point.about) || point.about.person === person,
			);
	}
	private quiet({ key, mentor, until }: Request<"quiet">) {
		this.quietFor(key, mentor, personOf(mentor), until);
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
				const text = this.actions.get(comment.key)?.action.input.text;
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
	private person({ session, item: id, person }: Request<"person">): PersonPicture {
		const item = this.item(id);
		const readers = this.people({ item: id });
		const entries = Object.entries(item.entries).filter(([, entry]) => entry.person === person);
		const personal = Object.values(item.problems).filter(
			(problem) => problem.personal === true && problem.people.includes(person),
		);
		return {
			person,
			...(item.quiet[person] === undefined ? {} : { quietUntil: item.quiet[person] }),
			asked: this.askedElsewhere(person, id, readers),
			points: this.points(session, person),
			said: entries
				.filter(([, entry]) => entry.state === "said" || entry.state === "saying")
				.filter(([, entry]) => item.problems[entry.problem]?.personal !== true)
				.map(([key, entry]) => ({
					problem: entry.problem,
					place: entry.place,
					state: entry.state,
					...(this.reactions.has(`${id}|${key}`)
						? { reaction: this.reactions.get(`${id}|${key}`) ?? "" }
						: {}),
				})),
			history: (this.facts.history[person] ?? []).filter((one) =>
				readers.every((reader) => one.sources.every((source) => this.opens(reader, source))),
			),
			personal: personal.length,
		};
	}
	/**
	 * A task as a session may see it. That it runs is known to everybody on its subject, so nobody
	 * starts it twice. Its words are shown only if each reader of the session may open them.
	 */
	private taskFor(session: Address, task: Task): Task {
		const mine = this.people(circles(session)[0] ?? { people: [] });
		const may = (sources: Source[]) =>
			mine.every((person) => sources.every((source) => this.opens(person, source)));
		const { by } = task.instruction;
		const readers = typeof by === "string" ? circles(by)[0] : { people: [by.person] };
		const { result, offered, waitsFor, ...rest } = task;
		const shown =
			by === session || may([{ kind: "conversation", id: "", readers: readers ?? { people: [] } }]);
		return {
			...rest,
			...(shown ? {} : { instruction: { ...task.instruction, text: "" }, inputs: [] }),
			...(offered === undefined ? {} : { offered: shown ? offered : { ...offered, why: "" } }),
			...(waitsFor === undefined || !shown ? {} : { waitsFor }),
			...(result === undefined || !(task.owner === session || may(result.sources))
				? {}
				: { result }),
		};
	}
	look(session: Address, matter: Ref): Picture {
		const about = (matters: Ref[]) => matters.some((one) => same(one, matter));
		const mine = circles(session)[0] ?? { people: [] };
		const may = (message: Message) =>
			message.from === session ||
			message.to.includes(session) ||
			this.people(mine).every((person) =>
				message.sources.every((source) => this.opens(person, source)),
			);
		const open = [...this.messages.values()]
			.filter((message) => about(message.matters) && message.expects !== "nothing" && may(message))
			.map((message) => ({
				message,
				deliveries: this.deliveries
					.filter((one) => one.message === message.id && !done(one.state))
					.map(({ circle: _circle, ...one }) => one),
			}))
			.filter((one) => one.deliveries.length > 0);
		const picture: Picture = {
			matter,
			tasks: [...this.tasks.values()]
				.filter((task) => about(task.matters))
				.map((task) => this.taskFor(session, task)),
			open,
		};
		const item = matter.kind === "item" ? this.items.get(matter.id) : undefined;
		if (item !== undefined) {
			picture.item = {
				n: item.n,
				revision: item.revision,
				problems: Object.values(item.problems),
				entries: Object.entries(item.entries).map(([key, entry]) => ({ key, ...entry })),
				advice: item.advice,
			};
		}
		return picture;
	}

	private start(request: Request<"start">): Response<"start"> {
		const pictures = () => request.matters.map((matter) => this.look(request.by, matter));
		const known = [...this.tasks.values()].find((task) => task.key === request.key);
		if (known !== undefined) {
			return { task: known, existing: true, pictures: pictures() };
		}
		const task: Task = {
			id: `task-${String(this.tasks.size + 1)}`,
			key: request.key,
			matters: request.matters,
			owner: request.by,
			version: 1,
			state: "running",
			instruction: { generation: 1, text: request.text, by: request.by },
			inputs: request.inputs,
			cause: request.cause,
		};
		this.tasks.set(task.id, task);
		return { task, existing: false, pictures: pictures() };
	}
	private task(request: Request<"task">): Response<"task"> {
		const task = this.tasks.get(request.task);
		if (task === undefined) {
			return { ok: false, reason: "unknown" };
		}
		if (task.version !== request.version) {
			return { ok: false, reason: "stale", owner: task.owner };
		}
		const owner = same(task.owner, request.by);
		const person = typeof request.by !== "string";
		const offered = task.offered?.to === request.by;
		const allowed =
			request.do === "accept" || request.do === "decline"
				? offered
				: owner || (person && request.do !== "finish");
		if (!allowed) {
			return { ok: false, reason: "notYours", owner: task.owner };
		}
		this.change(task, request);
		return { ok: true, task };
	}
	private change(task: Task, request: Request<"task">) {
		const { by } = request;
		switch (request.do) {
			case "steer": {
				task.instruction = { generation: task.instruction.generation + 1, text: request.text, by };
				break;
			}
			case "wait": {
				task.state = "waiting";
				task.waitsFor = request.for;
				break;
			}
			case "stop": {
				task.state = "stopped";
				break;
			}
			case "handOver": {
				task.offered = { to: request.to, why: request.why };
				this.wake(request.to, "next", `task ${task.id} offered`);
				break;
			}
			case "accept": {
				if (typeof task.owner === "string" && typeof by === "string") {
					task.givenBy = task.owner;
					task.owner = by;
					task.version += 1;
				}
				delete task.offered;
				break;
			}
			case "decline": {
				delete task.offered;
				task.waitsFor = `declined: ${request.why}`;
				if (typeof task.owner === "string") {
					this.wake(task.owner, "next", `task ${task.id} declined`);
				}
				break;
			}
			case "giveBack": {
				if (typeof by === "object") {
					delete task.with;
				} else if (task.givenBy !== undefined) {
					task.owner = task.givenBy;
					task.state = "givenBack";
					task.version += 1;
					this.wake(task.givenBy, "next", `task ${task.id} returned`);
				}
				break;
			}
			case "lend": {
				this.tick += 1;
				task.with = { agent: request.agent, of: request.of, since: String(this.tick) };
				break;
			}
			case "finish": {
				task.state = "done";
				task.result = {
					text: request.text,
					sources: request.sources,
					...(request.madeOn === undefined ? {} : { madeOn: request.madeOn }),
				};
				if (task.givenBy !== undefined) {
					this.wake(task.givenBy, "next", `task ${task.id} done`);
				}
				break;
			}
			default: {
				break;
			}
		}
	}
	private followers(subject: string) {
		const sessions = this.follows.get(subject) ?? new Set<Address>();
		this.follows.set(subject, sessions);
		return sessions;
	}
	private follow({ session, subject, stop }: Request<"follow">) {
		if (stop === true) {
			this.followers(keyOf(subject)).delete(session);
		} else {
			this.followers(keyOf(subject)).add(session);
		}
		return { ok: true } as const;
	}
	private know(row: Request<"know">) {
		this.knows.push(row);
		return { ok: true } as const;
	}
	/** Sessions by what they know, only where every reader of the asker may see that they do. */
	private whoKnows({ session, about }: Request<"whoKnows">): Response<"whoKnows"> {
		const words = about
			.toLowerCase()
			.split(/\s+/u)
			.filter((word) => word.length > 2);
		const readers = this.people(circles(session)[0] ?? { people: [] });
		const sessions = this.knows
			.filter((row) => row.session !== session && !this.gone.has(row.session))
			.filter((row) => words.some((word) => row.subject.toLowerCase().includes(word)))
			.filter((row) => readers.every((reader) => this.people(row.readers).includes(reader)))
			.map(({ readers: _readers, ...row }) => row);
		return { sessions };
	}
	private open(request: Request<"open">): Response<"open"> {
		const conversation: JointConversation = {
			id: `conversation-${String(this.conversations.size + 1)}`,
			openedBy: request.by,
			members: [...new Set([request.by, ...request.members])],
			question: request.question,
			matters: request.matters,
		};
		this.conversations.set(conversation.id, conversation);
		for (const member of conversation.members) {
			if (typeof member === "string" && member !== request.by) {
				this.wake(member, "next", `${conversation.id} opened`);
			}
		}
		return { ok: true, conversation };
	}
	private close({ by, conversation: id, text }: Request<"close">) {
		const conversation = this.conversations.get(id);
		if (conversation !== undefined && conversation.result === undefined) {
			this.tick += 1;
			conversation.result = { text, by, at: String(this.tick) };
			for (const member of conversation.members) {
				if (typeof member === "string" && member !== by) {
					this.wake(member, "next", `${id} ended with a result`);
				}
			}
		}
		return { ok: true } as const;
	}

	private item(id: Id) {
		const item = this.items.get(id);
		if (item === undefined) {
			throw new Error(`Unknown item ${id}`);
		}
		return item;
	}
	private advise(request: Request<"advise">): Response<"advise"> {
		const person = personOf(request.mentor);
		const released =
			this.reach(work(request.item), [request.conversation]) !== undefined ||
			this.allowances.some(
				(one) =>
					one.person === person &&
					one.ended === undefined &&
					one.scope !== "once" &&
					this.receivers(one.to).includes(work(request.item)),
			);
		const before = this.item(request.item).n;
		const answer = protocol.advise(
			this.item(request.item),
			request.key,
			{
				mentor: request.mentor,
				person,
				kind: request.kind,
				...(request.text === undefined ? {} : { text: request.text }),
				...(request.until === undefined ? {} : { until: request.until }),
			},
			released,
		);
		this.news(request.item, before + 1);
		return answer;
	}
	private take(request: Request<"take">): Response<"take"> {
		const item = this.item(request.item);
		const before = item.n;
		const answer = protocol.take(
			item,
			request.mentor,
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
			request.mentor,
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
			return answer;
		}
		if (!this.actions.has(request.key)) {
			const people = new Set(request.covers.map((key) => item.entries[key]?.person));
			const briefings = [...this.briefings.values()]
				.filter((one) => one.ended === undefined && this.receivers(one.to).includes(request.by))
				.filter((one) =>
					one.points.some((point) => "person" in point.about && people.has(point.about.person)),
				)
				.map((one) => one.id);
			this.actions.set(request.key, { item: request.item, action: request.action, briefings });
		}
		this.news(request.item, before + 1);
		if (this.sendsAtOnce) {
			this.flush();
		}
		return { ok: true, n: item.n, intent: answer.intent };
	}

	private settleIntent({ item: id, key, person, sent }: Request<"settle">): Response<"settle"> {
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

	private wake(session: Address, urgency: Urgency, why: string) {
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
