// Every order of the events around one item, with a crash and a second delivery at each step.
// The world holds the three stores (database, tool, the sessions' own objects) and the messages
// in flight between them. It calls the same protocol functions as the database does.

import { createHash } from "node:crypto";

import * as protocol from "./protocol.ts";

type Message =
	| { to: "database"; what: "reply"; id: string; thread: string }
	| { to: "tool"; what: "comment"; key: string; attempted: number }
	| { to: "database"; what: "receipt"; key: string };
interface Decision {
	decidedOn: number;
	covers: string[];
	dependsOn: string[];
	kind: protocol.Intent["kind"];
}
/** A Mentor's own object. `spoke` is its transcript; `holding` is lost in a crash. */
interface MentorState {
	alive: boolean;
	up: boolean;
	recovered: boolean;
	holding?: string;
	tokens: number;
	spoke: string[];
}
export interface World {
	/** The people on the item, each with a Mentor, and the number of threads. */
	of: { people: string[]; threads: number };
	db: protocol.Item;
	/** Comments that the tool holds, by the marker that the sender wrote into them. */
	tool: { marker: string; key: string }[];
	net: Message[];
	/** The work session's own object. `seen` and `view` are lost in a crash; `calls` is durable. */
	work: {
		up: boolean;
		seen: number;
		view: string[];
		calls: number;
		/** The people whose Mentor said "wait" when the work session read. */
		waiting: string[];
		reminded: boolean;
		refused: number;
		checked?: true;
		last?: Parameters<typeof protocol.send>[1];
	};
	mentors: Record<string, MentorState>;
	/** What really happened, kept apart from the protocol's own records so that the checks do not trust them. */
	truth: {
		decisions: Record<string, Decision>;
		toldPrivately: Record<string, number>;
		reviewed: number;
		/** Texts that were let through although their person wanted quiet. */
		disturbed: string[];
		/** What the work session decided not to say. */
		leftOut: string[];
		/** Who wants quiet now. */
		quiet?: string;
	};
	left: Budget;
}
export interface Budget {
	push: number;
	reply: number;
	withdraw: number;
	change: number;
	briefing: number;
	advise: number;
	crashWork: number;
	crashMentor: number;
	die: number;
	fail: number;
	lose: number;
	again: number;
	timeout: number;
	/** The tool refuses a comment and writes nothing. */
	refuse: number;
	/** The sender stops looking and nobody can prove what the try did. */
	unproven: number;
	/** The work session leaves a finding out, with a reason. */
	leave: number;
	/** A person says "not now"; the time ends later. */
	quiet: number;
}
/** A deliberately broken protocol. The exploration must find each one. */
export type Fault =
	| "no door"
	| "no claim"
	| "check and intent in two steps"
	| "no reminder"
	| "no check before a repeat"
	| "no take-back"
	| "no release needed"
	| "no marker"
	| "an unproven text is free again"
	| "two voices"
	| "quiet is only a wish"
	| "a preference keeps it off the work"
	| "every news stops always";
export interface Scenario {
	problems: number;
	/** Two people: the first problem is for Maya, the second for Jonas. Each has a Mentor. */
	people?: 2;
	/** Two threads: the first problem is in the first thread, the others in the second. */
	threads?: 2;
	/**
	 * The Mentors have left everything to the work session: all of them, or only the first one.
	 * Use it where a Mentor is not the subject: it keeps the number of states small.
	 */
	quiet?: true | 1;
	/** The first problem is serious. */
	serious?: true;
	budget: Partial<Budget>;
	fault?: Fault;
}
interface Step {
	label: string;
	/** A step that must happen for the system to come to rest. The others are the world's choices. */
	progress: boolean;
	run: (world: World) => void;
}

const everyone = ["maya", "jonas"];
const workspace = "team";
const mentorOf = (person: string) => protocol.mentorOf({ workspace }, person);
const writer = "work:pr-7";
const personOf = (entry: string) => entry.split("|")[1] ?? "";
const problemOf = (entry: string) => entry.split("|")[0] ?? "";
/** The thread in which a problem is discussed. */
const threadOf = (world: Pick<World, "of">, problem: string) =>
	world.of.threads === 2 && problem !== "P1" ? "t2" : "t1";
const threadsOf = (world: Pick<World, "of">) => (world.of.threads === 2 ? ["t1", "t2"] : ["t1"]);
const none: Budget = {
	push: 0,
	reply: 0,
	withdraw: 0,
	change: 0,
	briefing: 0,
	advise: 0,
	crashWork: 0,
	crashMentor: 0,
	die: 0,
	fail: 0,
	lose: 0,
	again: 0,
	timeout: 0,
	refuse: 0,
	unproven: 0,
	leave: 0,
	quiet: 0,
};

function start(scenario: Scenario): World {
	const people = everyone.slice(0, scenario.people ?? 1);
	const db = protocol.newItem(workspace, writer, "A");
	protocol.reviewStarted(db, "review-1:started");
	protocol.reviewCompleted(
		db,
		"review-1",
		"A",
		Array.from({ length: scenario.problems }, (_, index) => ({
			problem: `P${index + 1}`,
			people: [people[index % people.length] ?? ""],
			state: "open" as const,
			names: [`P${index + 1}`],
			...(scenario.serious === true && index === 0 ? { serious: true as const } : {}),
		})),
	);
	if (scenario.quiet !== undefined) {
		for (const person of scenario.quiet === true ? people : people.slice(0, 1)) {
			for (const key of open(db, "private", person)) {
				protocol.leave(db, mentorOf(person), key, "left to the work session");
			}
		}
	}
	return {
		of: { people, threads: scenario.threads ?? 1 },
		db,
		tool: [],
		net: [],
		work: { up: true, seen: 0, view: [], calls: 0, waiting: [], reminded: false, refused: 0 },
		mentors: Object.fromEntries(
			people.map((person) => [
				person,
				{ alive: true, up: true, recovered: true, tokens: 0, spoke: [] },
			]),
		),
		truth: { decisions: {}, toldPrivately: {}, reviewed: 1, disturbed: [], leftOut: [] },
		left: { ...none, ...scenario.budget },
	};
}

const open = (db: protocol.Item, place: protocol.Place, person?: string) =>
	Object.entries(db.entries)
		.filter(
			([, entry]) =>
				entry.place === place &&
				(person === undefined || entry.person === person) &&
				((entry.state === "planned" && !protocol.waitsForQuiet(db, entry)) ||
					(entry.state === "said" && entry.owes === true)),
		)
		.map(([key]) => key);
const hard = (db: protocol.Item) =>
	db.news.filter((news) => news.stops === "always" && news.by !== writer).length;

type Add = (label: string, progress: boolean, run: (world: World) => void) => void;
type Spend = (name: keyof Budget, label: string, run: (world: World) => void) => void;

function steps(world: World, fault: Fault | undefined): Step[] {
	const out: Step[] = [];
	const add: Add = (label, progress, run) => {
		out.push({ label, progress, run });
	};
	const spend: Spend = (name, label, run) => {
		if (world.left[name] > 0) {
			add(label, false, (next) => {
				next.left[name] -= 1;
				run(next);
			});
		}
	};
	outside(world, fault, add, spend);
	inFlight(world, fault, add, spend);
	sender(world, fault, add, spend);
	workSession(world, fault, add, spend);
	for (const person of world.of.people) {
		theMentor(world, person, fault, add, spend);
	}
	return out;
}

function outside(world: World, fault: Fault | undefined, add: Add, spend: Spend) {
	spend("push", "a push arrives", (next) => {
		protocol.push(next.db, `push-${String(next.left.push)}`, "B");
		next.truth.reviewed = 0;
	});
	if (world.db.revision === "B" && world.truth.reviewed === 0) {
		for (const repaired of [true, false]) {
			add(
				`the review of the new revision ends, P1 ${repaired ? "repaired" : "still open"}`,
				true,
				(next) => {
					next.truth.reviewed = 1;
					protocol.reviewCompleted(
						next.db,
						"review-2",
						"B",
						Object.values(next.db.problems).map((problem) => ({
							problem: problem.id,
							people: problem.people,
							state: problem.id === "P1" && repaired ? ("repaired" as const) : ("open" as const),
						})),
					);
				},
			);
		}
	}
	for (const thread of threadsOf(world)) {
		spend("reply", `somebody replies in the thread ${thread}`, (next) => {
			next.net.push({
				to: "database",
				what: "reply",
				id: `reply-${String(next.left.reply)}`,
				thread,
			});
		});
	}
	spend("withdraw", "another look withdraws P1", (next) => {
		protocol.resultChanged(next.db, "look-withdraw", "P1", "withdrawn");
	});
	spend("change", "another look changes P1", (next) => {
		protocol.resultChanged(next.db, `look-change-${String(next.left.change)}`, "P1", "changed");
	});
	const [first] = world.of.people;
	if (first !== undefined && world.truth.quiet === undefined) {
		spend("quiet", `${first} says "not now"`, (next) => {
			protocol.quiet(next.db, "quiet", mentorOf(first), first, "2027-01-04");
			if (fault === "a preference keeps it off the work") {
				const entry = next.db.entries[protocol.entryKey("P1", first, "work")];
				if (entry?.state === "planned") {
					entry.state = "closed";
				}
			}
			if (fault === "quiet is only a wish") {
				next.db.quiet = {};
			}
			next.truth.quiet = first;
		});
	} else if (first !== undefined) {
		add("the quiet time ends", true, (next) => {
			protocol.quiet(next.db, "quiet-ends", "the clock", first);
			delete next.truth.quiet;
		});
	}
	for (const person of [...world.of.people, undefined]) {
		spend("briefing", `the briefing about ${person ?? "the item"} changes`, (next) => {
			const by = person === undefined ? `workspace:${workspace}` : mentorOf(person);
			protocol.briefingChanged(next.db, `briefing-${String(next.left.briefing)}`, by, person);
		});
	}
}

// Messages in flight. Any of them can arrive at any time, twice, or (the sender's own) not at all.
function inFlight(world: World, fault: Fault | undefined, add: Add, spend: Spend) {
	for (const [index, message] of world.net.entries()) {
		const take = (next: World) => {
			next.net.splice(index, 1);
		};
		if (message.what === "reply") {
			add(`the reply event ${message.id} arrives`, true, (next) => {
				take(next);
				if (fault === "every news stops always") {
					protocol.arrive(next.db, {
						id: message.id,
						what: "reply",
						touches: [`thread:${message.thread}`],
						stops: "always",
					});
				} else {
					protocol.reply(next.db, message.id, message.thread);
				}
			});
		} else if (message.what === "comment") {
			add(`the tool takes the comment ${message.key}`, true, (next) => {
				take(next);
				const marker =
					fault === "no marker" ? `${message.key}#${String(next.tool.length)}` : message.key;
				if (!next.tool.some((comment) => comment.marker === marker)) {
					next.tool.push({ marker, key: message.key });
				}
				next.net.push({ to: "database", what: "receipt", key: message.key });
			});
			spend("refuse", `the tool refuses the comment ${message.key}`, (next) => {
				take(next);
				protocol.failed(next.db, message.key, "403");
			});
		} else {
			add(`the receipt of ${message.key} arrives`, true, (next) => {
				take(next);
				protocol.receipt(next.db, message.key, message.key);
			});
		}
		const first = world.net.findIndex((other) => JSON.stringify(other) === JSON.stringify(message));
		if (index === first) {
			spend("again", `${message.what} is delivered a second time`, (next) => {
				next.net.push(message);
			});
			if (message.what !== "reply") {
				spend("lose", `${message.what} of ${message.key} is lost`, take);
			}
		}
	}
}

// The sender of saved intents. It has no state of its own: a crash loses only what is in flight.
function sender(world: World, fault: Fault | undefined, add: Add, spend: Spend) {
	for (const intent of Object.values(world.db.intents)) {
		const tryIt = (next: World, absent?: "so far" | "for sure") => {
			const tried = absent === undefined ? undefined : { absent, marker: true };
			const go =
				fault === "no check before a repeat" || protocol.attempt(next.db, intent.key, tried).go;
			const saved = next.db.intents[intent.key];
			if (go && saved) {
				saved.state = "attempting";
				next.net.push({ to: "tool", what: "comment", key: intent.key, attempted: next.db.n });
			}
		};
		const look = (absent: "so far" | "for sure") => (next: World) => {
			if (next.tool.some((comment) => comment.key === intent.key)) {
				protocol.receipt(next.db, intent.key, intent.key);
			} else {
				tryIt(next, absent);
			}
		};
		const inTheAir = world.net.some(
			(message) => message.what !== "reply" && message.key === intent.key,
		);
		if (intent.state === "attempting") {
			spend("unproven", `the sender stops looking for ${intent.key}`, (next) => {
				protocol.uncertain(next.db, intent.key);
				if (fault === "an unproven text is free again") {
					protocol.settle(next.db, intent.key, false);
				}
			});
		}
		if (intent.state === "uncertain" && !inTheAir) {
			add(`a person looks for ${intent.key} in the tool`, true, (next) => {
				const sent = next.tool.some((comment) => comment.key === intent.key);
				protocol.settle(next.db, intent.key, sent);
			});
		}
		if (intent.state === "saved") {
			add(`the sender tries ${intent.key}`, true, (next) => {
				tryIt(next);
			});
		} else if (intent.state !== "attempting") {
			continue;
		} else if (inTheAir) {
			spend(
				"timeout",
				`the sender gives up waiting for ${intent.key} and looks it up`,
				look("so far"),
			);
		} else {
			add(
				`the sender looks ${intent.key} up in the tool, where nothing can land any more`,
				true,
				look("for sure"),
			);
		}
	}
}

function workSession(world: World, fault: Fault | undefined, add: Add, spend: Spend) {
	const { db, work } = world;
	if (!work.up) {
		add("the work session restarts", true, (next) => {
			next.work.up = true;
		});
		return;
	}
	spend("crashWork", "the work session crashes", (next) => {
		next.work = { ...next.work, up: false, seen: 0, view: [], waiting: [] };
		delete next.work.last;
	});
	// It decides on what it read. News can arrive between its reading and its send.
	if (work.seen < db.n) {
		add("the work session reads", true, (next) => {
			next.work.seen = next.db.n;
			next.work.view = open(next.db, "work");
			next.work.waiting = next.work.reminded
				? []
				: next.db.advice.filter((advice) => advice.kind === "wait").map((advice) => advice.person);
		});
	}
	if (work.last !== undefined) {
		const request = work.last;
		spend("again", "the same send arrives a second time", (next) => {
			protocol.send(next.db, request);
		});
	}
	if (work.view.length === 0) {
		return;
	}
	if (fault !== "no reminder" && work.view.some((key) => work.waiting.includes(personOf(key)))) {
		add("the work session's reminder fires", true, (next) => {
			next.work.waiting = [];
			next.work.reminded = true;
		});
	}
	const planned = work.view.find((key) => db.entries[key]?.state === "planned");
	if (planned !== undefined) {
		spend("leave", `the work session leaves out ${planned}`, (next) => {
			if (protocol.leave(next.db, writer, planned, "it is known", "saidThere").ok) {
				next.truth.leftOut.push(problemOf(planned));
				next.work.view = next.work.view.filter((key) => key !== planned);
			}
		});
	}
	// One text for each thread. A thread whose person is waited for stays until the reminder.
	for (const thread of threadsOf(world)) {
		const group = work.view.filter((key) => threadOf(world, problemOf(key)) === thread);
		if (group.length === 0 || group.some((key) => work.waiting.includes(personOf(key)))) {
			continue;
		}
		if (fault === "check and intent in two steps" && work.checked !== true) {
			add("the work session compares the state", true, (next) => {
				const probe = structuredClone(next.db);
				const answer = protocol.send(probe, {
					key: "probe",
					by: writer,
					kind: "tell",
					covers: [],
					dependsOn: [`thread:${thread}`],
					seen: next.work.seen,
					text: "",
				});
				if (answer.ok) {
					next.work.checked = true;
				} else {
					next.work.seen = next.db.n;
					next.work.view = open(next.db, "work");
				}
			});
			continue;
		}
		add(
			work.checked === true
				? "the work session saves its intent"
				: `the work session sends in the thread ${thread}`,
			true,
			(next) => {
				sendNow(next, fault, thread);
			},
		);
	}
}

function theMentor(world: World, person: string, fault: Fault | undefined, add: Add, spend: Spend) {
	const { db } = world;
	const mentor = mentorOf(person);
	const guide = world.mentors[person];
	if (guide === undefined) {
		return;
	}
	const mine = (next: World) => next.mentors[person] ?? guide;
	if (!guide.alive) {
		if (db.gone[mentor] !== true) {
			add(`the database learns that the Mentor of ${person} ended`, true, (next) => {
				protocol.ended(next.db, mentor);
			});
		}
		return;
	}
	if (!guide.up) {
		add(`the Mentor of ${person} restarts`, true, (next) => {
			mine(next).up = true;
		});
		return;
	}
	if (!guide.recovered) {
		add(`the Mentor of ${person} asks what it holds`, true, (next) => {
			for (const { token } of protocol.held(next.db, mentor)) {
				if (token !== undefined) {
					protocol.spoken(
						next.db,
						mentor,
						token,
						mine(next).spoke.includes(token) ? sayAll(next.db) : undefined,
					);
				}
			}
			mine(next).recovered = true;
		});
		return;
	}
	spend("die", `the Mentor of ${person} ends for good`, (next) => {
		mine(next).alive = false;
	});
	spend("crashMentor", `the Mentor of ${person} crashes`, (next) => {
		mine(next).up = false;
		mine(next).recovered = false;
		delete mine(next).holding;
	});
	for (const kind of ["consider", "wait"] as const) {
		for (const released of [true, false]) {
			const how = released ? "" : " from private words, without a release";
			spend("advise", `the Mentor of ${person} says "${kind}"${how}`, (next) => {
				protocol.advise(
					next.db,
					`advice-${String(next.left.advise)}`,
					{ mentor, person, kind, text: released ? "released" : "PRIVATE" },
					released || fault === "no release needed",
				);
			});
		}
	}
	const token = guide.holding;
	if (token === undefined) {
		if (open(db, "private", person).length > 0) {
			add(`the Mentor of ${person} takes what is open in private`, true, (next) => {
				const fresh = `m${String(mine(next).tokens)}`;
				mine(next).tokens += 1;
				const entries = open(next.db, "private", person);
				const fresher = entries.filter((key) => next.db.entries[key]?.state === "planned");
				if (protocol.take(next.db, mentor, fresh, entries).ok) {
					mine(next).holding = fresh;
					disturbs(next, fresher);
				}
			});
		}
		return;
	}
	if (guide.spoke.includes(token)) {
		add(`the Mentor of ${person} confirms what it said`, true, (next) => {
			protocol.spoken(next.db, mentor, token, sayAll(next.db));
			delete mine(next).holding;
		});
		return;
	}
	add(`the answer of the Mentor of ${person} stands`, true, (next) => {
		mine(next).spoke.push(token);
		for (const { key, token: holder } of protocol.held(next.db, mentor)) {
			if (holder === token && next.db.entries[key]?.receipt === undefined) {
				next.truth.toldPrivately[key] = (next.truth.toldPrivately[key] ?? 0) + 1;
			}
		}
	});
	spend("fail", `the answer of the Mentor of ${person} never comes`, (next) => {
		protocol.spoken(next.db, mentor, token);
		delete mine(next).holding;
	});
}

/** The model takes and tells all at once. What a text leaves out is a test of its own. */
const sayAll = (db: protocol.Item) => Object.keys(db.problems).join(" ");

/** Kept apart from the protocol: a text went out to somebody who wants quiet, and it is not serious. */
function disturbs(world: World, entries: readonly string[]) {
	const person = world.truth.quiet;
	for (const key of entries) {
		if (personOf(key) === person && world.db.problems[problemOf(key)]?.serious !== true) {
			world.truth.disturbed.push(key);
		}
	}
}
function sendNow(world: World, fault: Fault | undefined, thread: string) {
	const { db, work } = world;
	const view = work.view.filter(
		(key) => db.entries[key]?.place === "work" && threadOf(world, problemOf(key)) === thread,
	);
	const takeBack = view.filter((key) => db.entries[key]?.state === "said");
	const covers = takeBack.length > 0 ? takeBack : view;
	const kind = takeBack.length > 0 ? "takeBack" : "tell";
	const key = `w${work.calls}`;
	work.calls += 1;
	const unchecked = fault === "no door" || work.checked;
	delete work.checked;
	const request = {
		key,
		by: writer,
		kind,
		covers,
		dependsOn: [`thread:${thread}`],
		seen: unchecked ? db.n : work.seen,
		text: covers.map(problemOf).join(" "),
	} as const;
	work.last = request;
	const answer = protocol.send(db, request);
	if (answer.ok) {
		if (kind === "tell") {
			disturbs(world, covers);
		}
		world.truth.decisions[key] = {
			decidedOn: work.seen,
			covers,
			dependsOn: [...request.dependsOn],
			kind,
		};
		work.view = work.view.filter((entry) => !covers.includes(entry));
		work.refused = 0;
		if (fault === "no claim") {
			for (const entryId of covers) {
				const entry = db.entries[entryId];
				if (entry && kind === "tell") {
					entry.state = "planned";
				}
			}
		}
		return;
	}
	if (answer.reason === "stale") {
		work.refused += 1;
	}
	work.seen = answer.n;
	work.view = open(db, "work");
}

/** One voice for one point, once in each place, and none that disturbs somebody who wants quiet. */
function voices(world: World, told: Record<string, number>): string | undefined {
	const { db } = world;
	for (const [entry, count] of Object.entries(world.truth.toldPrivately)) {
		if (count > 1) {
			return `said twice in private: ${entry}`;
		}
		// A Mentor that ended between its answer and the record of it is the one exception.
		const person = personOf(entry);
		const onTheWork = told[protocol.entryKey(problemOf(entry), person, "work")] ?? 0;
		if (
			onTheWork > 0 &&
			world.mentors[person]?.alive === true &&
			db.problems[problemOf(entry)]?.serious !== true
		) {
			return `two voices on one point: ${entry} is also on the work`;
		}
	}
	const [disturbed] = world.truth.disturbed;
	if (disturbed !== undefined) {
		return `not serious, and written to somebody who wants quiet: ${disturbed}`;
	}
	return undefined;
}
/** What must hold in every state. Returns the first sentence that is false. */
function always(world: World, fault: Fault | undefined): string | undefined {
	const { db } = world;
	const told: Record<string, number> = {};
	for (const comment of world.tool) {
		const decision = world.truth.decisions[comment.key];
		if (decision?.kind !== "tell") {
			continue;
		}
		for (const entry of decision.covers) {
			told[entry] = (told[entry] ?? 0) + 1;
			if (told[entry] > 1) {
				return `said twice on the work: ${entry}`;
			}
		}
	}
	const wrong = voices(world, told);
	if (wrong !== undefined) {
		return wrong;
	}
	for (const message of world.net) {
		if (message.what !== "comment") {
			continue;
		}
		const decision = world.truth.decisions[message.key];
		const touches = new Set([
			"revision",
			"briefing",
			...(decision?.dependsOn ?? []),
			...(decision?.covers ?? []).flatMap((key) => [
				`briefing:${personOf(key)}`,
				`result:${problemOf(key)}`,
			]),
		]);
		const missed = db.news.find(
			(news) =>
				news.stops === "always" &&
				news.by !== writer &&
				news.n > (decision?.decidedOn ?? 0) &&
				news.n <= message.attempted &&
				news.touches.some((touch) => touches.has(touch)),
		);
		if (missed && fault !== "every news stops always") {
			return `sent on an outdated state: ${message.key} was decided at ${String(decision?.decidedOn)} and tried at ${String(message.attempted)}, after "${missed.what}" at ${String(missed.n)}`;
		}
	}
	if (db.advice.some((advice) => advice.text === "PRIVATE")) {
		return "the work session can read what the person did not release";
	}
	if (world.work.refused > 1 + hard(db)) {
		return `the work session was refused ${String(world.work.refused)} times in a row; only ${String(hard(db))} pieces of news can stop it always`;
	}
	return undefined;
}

/** The sentence for an open problem that has no text on the work, if that is wrong. */
function untold(world: World, problem: protocol.Problem): string | undefined {
	if (problem.state !== "open" || world.truth.leftOut.includes(problem.id)) {
		return undefined;
	}
	if (problem.serious === true) {
		return `lost: ${problem.id} is serious, was never told on the work, and nobody decided that`;
	}
	const inPrivate = protocol.entryKey(problem.id, problem.people[0] ?? "", "private");
	return problem.version === 1 && world.truth.toldPrivately[inPrivate] === undefined
		? `lost: ${problem.id} is open and was told nowhere`
		: undefined;
}
/** What must hold when nothing more can happen. */
function atRest(world: World): string | undefined {
	const { db } = world;
	for (const [key, entry] of Object.entries(db.entries)) {
		if (entry.state === "planned" || entry.state === "saying") {
			return `waits forever: ${key} is ${entry.state}`;
		}
	}
	for (const intent of Object.values(db.intents)) {
		if (intent.state === "saved" || intent.state === "attempting") {
			return `waits forever: the intent ${intent.key} is ${intent.state}`;
		}
	}
	for (const [id, problem] of Object.entries(db.problems)) {
		const key = protocol.entryKey(id, problem.people[0] ?? "", "work");
		const entry = db.entries[key];
		if (entry === undefined) {
			return `lost: ${id} has no entry on the work`;
		}
		const comments = world.tool.filter(
			(comment) => world.truth.decisions[comment.key]?.covers.includes(key) === true,
		);
		const tell = comments.find((comment) => world.truth.decisions[comment.key]?.kind === "tell");
		const lost = tell === undefined ? untold(world, problem) : undefined;
		if (lost !== undefined) {
			return lost;
		}
		if (tell !== undefined) {
			const decidedOn = world.truth.decisions[tell.key]?.decidedOn ?? 0;
			const changedLater = db.news.filter(
				(news) =>
					news.n > decidedOn && news.stops === "always" && news.touches.includes(`result:${id}`),
			);
			const corrected = comments.filter(
				(comment) => world.truth.decisions[comment.key]?.kind === "takeBack",
			);
			const last = changedLater.at(-1);
			const sawLast = corrected.some(
				(comment) => (world.truth.decisions[comment.key]?.decidedOn ?? 0) >= (last?.n ?? 0),
			);
			if (last !== undefined && problem.state !== "repaired" && !sawLast) {
				return `${id} was told on the work, changed afterwards, and never corrected there`;
			}
		}
	}
	if (world.work.seen < db.n) {
		return "the work session has not read the last news";
	}
	return undefined;
}

export interface Found {
	states: number;
	rests: number;
	/** The first false sentence, with the steps that lead to it. */
	broken?: { sentence: string; steps: string[] };
	mostRefusals: number;
}

const key = (world: World) => {
	world.net.sort((a, b) => (JSON.stringify(a) < JSON.stringify(b) ? -1 : 1));
	return JSON.stringify(world);
};
const short = (text: string) => createHash("md5").update(text).digest("base64");

/** The faults that act on the plan after each step. */
function breakEntries(world: World, fault: Fault | undefined) {
	for (const entry of Object.values(world.db.entries)) {
		if (fault === "two voices" && entry.elsewhere === true) {
			entry.state = "planned";
			delete entry.elsewhere;
		}
		if (fault === "no take-back") {
			delete entry.owes;
		}
	}
}
/** Visit every reachable state once. */
export function explore(scenario: Scenario, limit = 4_000_000): Found {
	const first = start(scenario);
	const seen = new Map<string, number>([[short(key(first)), 0]]);
	const parents: [number, string][] = [[-1, "the review ends"]];
	const progress: number[][] = [[]];
	const rest: boolean[] = [false];
	// Breadth first, so the steps to a false sentence are the shortest ones.
	const queue: (World | undefined)[] = [first];
	let rests = 0;
	let mostRefusals = 0;
	const trace = (id: number) => {
		const labels: string[] = [];
		for (let at = id; at >= 0; at = parents[at]?.[0] ?? -1) {
			labels.unshift(parents[at]?.[1] ?? "");
		}
		return labels;
	};
	for (let id = 0; id < queue.length; id += 1) {
		const world = queue[id];
		if (world === undefined) {
			break;
		}
		queue[id] = undefined;
		mostRefusals = Math.max(mostRefusals, world.work.refused);
		const sentence = always(world, scenario.fault);
		if (sentence !== undefined) {
			return { states: seen.size, rests, mostRefusals, broken: { sentence, steps: trace(id) } };
		}
		const next = steps(world, scenario.fault);
		if (!next.some((step) => step.progress)) {
			rests += 1;
			rest[id] = true;
			const unfinished = atRest(world);
			if (unfinished !== undefined) {
				return {
					states: seen.size,
					rests,
					mostRefusals,
					broken: { sentence: unfinished, steps: trace(id) },
				};
			}
		}
		for (const step of next) {
			const after = structuredClone(world);
			step.run(after);
			breakEntries(after, scenario.fault);
			const hash = key(after);
			let to = seen.get(short(hash));
			if (to === undefined) {
				to = seen.size;
				seen.set(short(hash), to);
				parents.push([id, step.label]);
				progress.push([]);
				rest.push(false);
				queue.push(after);
				if (seen.size > limit) {
					throw new Error(`More than ${String(limit)} states`);
				}
			}
			if (step.progress) {
				progress[id]?.push(to);
			}
		}
	}
	const circle = cycle(progress);
	if (circle !== undefined) {
		return {
			states: seen.size,
			rests,
			mostRefusals,
			broken: {
				sentence: "the system can go in a circle without coming to rest",
				steps: trace(circle),
			},
		};
	}
	return { states: seen.size, rests, mostRefusals };
}

/** A state on a circle of steps that must happen, if there is one: then the system may never come to rest. */
function cycle(edges: number[][]): number | undefined {
	const color = new Uint8Array(edges.length);
	for (let root = 0; root < edges.length; root += 1) {
		if (color[root] !== 0) {
			continue;
		}
		const stack: [number, number][] = [[root, 0]];
		color[root] = 1;
		while (stack.length > 0) {
			const top = stack.at(-1);
			if (top === undefined) {
				break;
			}
			const [node, index] = top;
			const to = edges[node]?.[index];
			if (to === undefined) {
				color[node] = 2;
				stack.pop();
				continue;
			}
			top[1] = index + 1;
			if (color[to] === 1) {
				return to;
			}
			if (color[to] === 0) {
				color[to] = 1;
				stack.push([to, 0]);
			}
		}
	}
	return undefined;
}
