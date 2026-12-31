// One item's feedback plan and the check at the door. Every exported function is one
// database transaction under the item's lock. The functions change the item in place;
// a caller that must keep the old state clones it first.

/** What a piece of news touches: `revision`, `result:<problem>`, `thread:<id>`, `briefing:<person>`, `briefing` (about the item itself), `advice:<person>`, `entry:<key>`. */
export type Touch = string;
/** `always`: it makes a text wrong or not allowed. `once`: it is one more voice. `never`: it is only known. */
export type Stops = "always" | "once" | "never";
export interface News {
	n: number;
	id: string;
	what: string;
	touches: Touch[];
	stops: Stops;
	/** The session that caused it. News never stops its own author. */
	by?: string;
}
export type Place = "work" | "private";
export interface Where {
	path: string;
	line?: number;
	/** The last line, if it is more than one. */
	end?: number;
}
export interface Problem {
	id: string;
	/** The people it is told to. `tool:<id>` is a tool account that no person has linked. */
	people: string[];
	/** About a person's own reviews or comments: for this person only, so it has no entry on the work. */
	personal?: true;
	/** Severity MAJOR or CRITICAL. A private talk does not close it on the work, and quiet does not delay it there. */
	serious?: true;
	/** Where it is, and the names in it: of a function, a column, a heading. They show whether a text is about it. */
	where?: Where[];
	names?: string[];
	state: "open" | "repaired" | "withdrawn";
	version: number;
	revision: string;
}
/** Why a serious finding is left out on the work. What a person prefers is none of these. */
export type Because = "fixed" | "saidThere" | "wrong";
export interface Entry {
	problem: string;
	person: string;
	place: Place;
	state: "planned" | "saying" | "said" | "closed";
	/** The saved intent (work) or the token of the Mentor that took it (private). */
	held?: string;
	receipt?: string;
	/** The result changed after it was told here: the writer of this place owes the correction in words. */
	owes?: true;
	tookBack?: true;
	/** Closed because the same person is told in the other place. It opens again if that text never comes. */
	elsewhere?: true;
	/** Nobody could prove whether the comment was sent. It stays held until a person says it. */
	unsure?: true;
	/** Why it is closed, or why the last try did not write it. */
	reason?: string;
	/** The kind of the reason, for a serious finding that the work session left out. */
	because?: Because;
}
export interface Intent {
	key: string;
	by: string;
	kind: "tell" | "takeBack";
	covers: string[];
	/** For each entry in `covers`: the parts of the text that tell it, `summary` or `n0`, `n1` for the notes in their order. */
	parts: string[][];
	dependsOn: Touch[];
	seen: number;
	/** `failed`: the tool refused it and wrote nothing. `uncertain`: nobody could prove what the try did. */
	state: "saved" | "attempting" | "confirmed" | "notAttempted" | "failed" | "uncertain";
	reason?: string;
	receipt?: string;
}
export interface Advice {
	mentor: string;
	person: string;
	kind: "nothing" | "consider" | "wait";
	text?: string;
	until?: string;
	n: number;
}
export interface Item {
	n: number;
	revision: string;
	/** A person has one Mentor in each workspace: `mentor:<workspace>/<person>`. */
	workspace: string;
	/** The one session that writes on the work. */
	writer: string;
	news: News[];
	arrived: Record<string, number>;
	problems: Record<string, Problem>;
	entries: Record<string, Entry>;
	intents: Record<string, Intent>;
	advice: Advice[];
	/** The number at which a sender was last refused. One reading lets it pass news that stops once. */
	pass: Record<string, number>;
	/** The people who want quiet, and until when. No session learns the reason. Something serious still goes out. */
	quiet: Record<string, string>;
	/** The sessions whose private entries are free because they ended or failed. */
	gone: Record<string, true>;
}
export interface Refusal {
	ok: false;
	reason:
		| "stale"
		| "held"
		| "notYours"
		| "notReleased"
		| "unknown"
		| "told"
		| "quiet"
		| "noReason"
		/** The text is not about an entry that it says it tells. Nothing was sent. */
		| "notInText"
		/** It may not be sent now, or the tool takes no such action. `why` says it in words. Nothing was sent. */
		| "notAllowed";
	n: number;
	news: News[];
	why?: string;
}
type Ok<T> = { ok: true; n: number } & T;

export const entryKey = (problem: string, person: string, place: Place) =>
	`${problem}|${person}|${place}`;
export const mentorOf = (item: Pick<Item, "workspace">, person: string) =>
	`mentor:${item.workspace}/${person}`;
/** A tool account without a person has no Mentor, so nothing is planned for it in private. */
const hasMentor = (person: string) => !person.startsWith("tool:");
export function newItem(workspace: string, writer: string, revision: string): Item {
	return {
		n: 0,
		revision,
		workspace,
		writer,
		news: [],
		arrived: {},
		problems: {},
		entries: {},
		intents: {},
		advice: [],
		pass: {},
		quiet: {},
		gone: {},
	};
}

const writerOf = (item: Item, entry: Entry) =>
	entry.place === "work" ? item.writer : mentorOf(item, entry.person);
const refuse = (item: Item, reason: Refusal["reason"], news: News[] = []): Refusal => ({
	ok: false,
	reason,
	n: item.n,
	news,
});

/** Record a piece of news. The same id a second time changes nothing and returns the first number. */
export function arrive(item: Item, news: Omit<News, "n">) {
	const known = item.arrived[news.id];
	if (known !== undefined) {
		return known;
	}
	item.n += 1;
	item.arrived[news.id] = item.n;
	item.news.push({ ...news, n: item.n });
	return item.n;
}

const touchesOf = (item: Item, covers: readonly string[], dependsOn: readonly Touch[]) => {
	const touches = new Set<Touch>(["revision", "briefing", ...dependsOn]);
	for (const key of covers) {
		const entry = item.entries[key];
		if (entry) {
			touches.add(`entry:${key}`);
			touches.add(`result:${entry.problem}`);
			touches.add(`briefing:${entry.person}`);
			touches.add(`advice:${entry.person}`);
		}
	}
	return touches;
};
/** The news that a session has not read. It comes with every refusal, so one reading is enough. */
export function since(item: Item, by: string, seen: number) {
	return item.news.filter((news) => news.n > seen && news.by !== by);
}
function unseen(item: Item, by: string, seen: number, touches: Set<Touch>) {
	return item.news.filter(
		(news) => news.n > seen && news.by !== by && news.touches.some((touch) => touches.has(touch)),
	);
}

export function push(item: Item, id: string, revision: string) {
	if (item.arrived[id] !== undefined) {
		return item.n;
	}
	item.revision = revision;
	return arrive(item, { id, what: "revision", touches: ["revision"], stops: "always" });
}
export function reply(item: Item, id: string, thread: string) {
	return arrive(item, { id, what: "reply", touches: [`thread:${thread}`], stops: "once" });
}
export function reviewStarted(item: Item, id: string) {
	return arrive(item, { id, what: "review started", touches: [], stops: "never" });
}

function changed(item: Item, problem: Problem) {
	for (const entry of Object.values(item.entries)) {
		if (entry.problem !== problem.id) {
			continue;
		}
		if (entry.state === "planned" && problem.state !== "open") {
			entry.state = "closed";
			entry.reason = problem.state;
		} else if (entry.state === "said" && problem.state !== "repaired") {
			entry.owes = true;
		} else if (entry.state === "saying" && entry.place === "work") {
			const intent = entry.held === undefined ? undefined : item.intents[entry.held];
			if (intent?.state === "saved") {
				release(item, intent);
			}
		}
	}
}
function release(item: Item, intent: Intent) {
	intent.state = "notAttempted";
	for (const key of intent.covers) {
		const entry = item.entries[key];
		if (entry?.held !== intent.key) {
			continue;
		}
		delete entry.held;
		delete entry.unsure;
		if (intent.kind === "takeBack") {
			entry.state = "said";
		} else {
			reopen(item, entry);
		}
	}
}
const otherPlace = (item: Item, entry: Entry) =>
	item.entries[entryKey(entry.problem, entry.person, entry.place === "work" ? "private" : "work")];
const staysOnTheWork = (item: Pick<Item, "problems">, entry: Entry) =>
	entry.place === "work" && item.problems[entry.problem]?.serious === true;
function closeElsewhere(entry: Entry) {
	entry.state = "closed";
	entry.elsewhere = true;
	entry.reason = entry.place === "work" ? "told in private" : "told on the work";
}
/** One voice for one point: who takes an entry closes the same point in the other place. */
function claim(item: Item, entry: Entry) {
	const other = otherPlace(item, entry);
	delete entry.elsewhere;
	delete entry.reason;
	if (other?.state === "planned" && !staysOnTheWork(item, other)) {
		closeElsewhere(other);
	}
}
/** The text of an entry never came. The point is free again, in both places. */
function reopen(item: Item, entry: Entry) {
	const other = otherPlace(item, entry);
	const state = item.problems[entry.problem]?.state;
	if (state !== "open") {
		entry.state = "closed";
		entry.reason = state;
	} else if (
		(other?.state === "saying" || other?.state === "said") &&
		!staysOnTheWork(item, entry)
	) {
		closeElsewhere(entry);
	} else {
		entry.state = "planned";
	}
	freeAgain(item, other);
}
function freeAgain(item: Item, entry: Entry | undefined) {
	if (entry?.elsewhere !== true) {
		return;
	}
	const state = item.problems[entry.problem]?.state;
	const gone = entry.place === "private" && item.gone[mentorOf(item, entry.person)] === true;
	delete entry.elsewhere;
	delete entry.reason;
	if (state === "open" && !gone) {
		entry.state = "planned";
	} else {
		entry.reason = gone ? "the Mentor ended" : state;
	}
}
function plan(item: Item, problem: Problem) {
	for (const person of problem.people) {
		for (const place of problem.personal
			? (["private"] as const)
			: (["work", "private"] as const)) {
			if (place === "private" && !hasMentor(person)) {
				continue;
			}
			const key = entryKey(problem.id, person, place);
			item.entries[key] ??=
				place === "private" && item.gone[mentorOf(item, person)] === true
					? { problem: problem.id, person, place, state: "closed", reason: "the Mentor ended" }
					: { problem: problem.id, person, place, state: "planned" };
		}
	}
}

/**
 * Results of a review. A new problem gets a planned entry for each person and place.
 * A known problem keeps its entries: what was said is not said again.
 */
export function reviewCompleted(
	item: Item,
	id: string,
	revision: string,
	results: {
		problem: string;
		people: string[];
		state: "open" | "repaired";
		personal?: true;
		serious?: true;
		where?: Where[];
		names?: string[];
	}[],
) {
	if (item.arrived[id] !== undefined) {
		return item.n;
	}
	const touches: Touch[] = [];
	for (const result of results) {
		const known = item.problems[result.problem];
		// A push moves lines, so the newest review says where a problem is.
		if (known !== undefined) {
			known.where = result.where ?? known.where;
			known.names = result.names ?? known.names;
		}
		if (known === undefined) {
			if (result.state === "open") {
				const problem: Problem = {
					id: result.problem,
					people: result.people,
					state: "open",
					version: 1,
					revision,
					...(result.personal ? { personal: true } : {}),
					...(result.serious ? { serious: true } : {}),
					...(result.where ? { where: result.where } : {}),
					...(result.names ? { names: result.names } : {}),
				};
				item.problems[result.problem] = problem;
				plan(item, problem);
			}
		} else if (known.state !== result.state && known.state !== "withdrawn") {
			known.state = result.state;
			known.version += 1;
			known.revision = revision;
			touches.push(`result:${known.id}`);
			changed(item, known);
		}
	}
	return arrive(item, {
		id,
		what: "completed review",
		touches,
		stops: touches.length > 0 ? "always" : "never",
	});
}

/** Another look confirmed, changed or withdrew a result. Confirmed is known and stops nothing. */
export function resultChanged(
	item: Item,
	id: string,
	problemId: string,
	outcome: "confirmed" | "changed" | "withdrawn",
) {
	const problem = item.problems[problemId];
	if (item.arrived[id] !== undefined || problem === undefined || problem.state === "withdrawn") {
		return item.n;
	}
	if (outcome === "confirmed") {
		return arrive(item, { id, what: "result confirmed", touches: [], stops: "never" });
	}
	problem.version += 1;
	if (outcome === "withdrawn") {
		problem.state = "withdrawn";
	}
	const n = arrive(item, {
		id,
		what: `result ${outcome}`,
		touches: [`result:${problemId}`],
		stops: "always",
	});
	changed(item, problem);
	return n;
}

/**
 * A briefing changed or ended, or the person said "please don't". One about a person stops
 * what is written to that person. One about the item, with no person, stops every text on it.
 */
export function briefingChanged(item: Item, id: string, by: string, person?: string) {
	return arrive(item, {
		id,
		what: "briefing",
		touches: [person === undefined ? "briefing" : `briefing:${person}`],
		stops: "always",
		by,
	});
}

/**
 * A person wants quiet until a time, or no longer (`until` absent: they said so, or the time has
 * come). The caller has the clock. It reaches every item, so every session knows it.
 */
export function quiet(item: Item, id: string, by: string, person: string, until?: string) {
	if (item.arrived[id] !== undefined) {
		return item.n;
	}
	if (until === undefined) {
		item.quiet = Object.fromEntries(Object.entries(item.quiet).filter(([one]) => one !== person));
	} else {
		item.quiet[person] = until;
	}
	const concerned = Object.values(item.entries).some(
		(entry) => entry.person === person && (entry.state === "planned" || entry.state === "saying"),
	);
	return concerned
		? arrive(item, {
				id,
				what:
					until === undefined
						? `${person} wants quiet no longer`
						: `${person} wants quiet until ${until}`,
				touches: [`briefing:${person}`],
				stops: "always",
				by,
			})
		: item.n;
}
/** What waits because its person wants quiet. Something serious does not wait. */
export const waitsForQuiet = (item: Item, entry: Entry) =>
	item.quiet[entry.person] !== undefined && item.problems[entry.problem]?.serious !== true;

/**
 * What a Mentor adds after a review. It is read by everybody who reads the work session,
 * so it needs the person's release or sources that everybody on the work may open.
 */
export function advise(
	item: Item,
	id: string,
	advice: Omit<Advice, "n">,
	released: boolean,
): Ok<object> | Refusal {
	if (advice.mentor !== mentorOf(item, advice.person)) {
		return refuse(item, "notYours");
	}
	if (!released && advice.kind !== "nothing") {
		return refuse(item, "notReleased");
	}
	if (item.arrived[id] === undefined) {
		const n = arrive(item, {
			id,
			what: `advice ${advice.kind}`,
			touches: [`advice:${advice.person}`],
			stops: advice.kind === "nothing" ? "never" : "once",
			by: advice.mentor,
		});
		item.advice = item.advice.filter((old) => old.mentor !== advice.mentor);
		item.advice.push({ ...advice, n });
	}
	return { ok: true, n: item.n };
}

/** The writer of a place decides that a problem is not told there, and says why, also for a serious one. The problem stays in the person's record. */
export function leave(
	item: Item,
	by: string,
	key: string,
	reason: string,
	because?: Because,
): Ok<object> | Refusal {
	const entry = item.entries[key];
	if (entry === undefined) {
		return refuse(item, "unknown");
	}
	if (writerOf(item, entry) !== by) {
		return refuse(item, "notYours");
	}
	if (entry.state !== "planned") {
		return refuse(item, "held");
	}
	if (reason.trim() === "" || (staysOnTheWork(item, entry) && because === undefined)) {
		return refuse(item, "noReason");
	}
	entry.state = "closed";
	entry.reason = reason;
	if (because !== undefined) {
		entry.because = because;
	}
	arrive(item, {
		id: `leave:${key}:${item.n}`,
		what: "plan",
		touches: [`entry:${key}`],
		stops: "never",
		by,
	});
	return { ok: true, n: item.n };
}

/**
 * The serious findings that a work session neither said nor left out. When it wants to end its turn
 * with one, it is reminded first. The same finding in the same version has the same `key`, so it is
 * reminded once, also after a restart.
 */
export const unsaid = (item: Pick<Item, "entries" | "problems">) =>
	Object.entries(item.entries)
		.filter(([, entry]) => entry.state === "planned" && staysOnTheWork(item, entry))
		.map(([entry, { problem }]) => ({
			entry,
			key: `unsaid:${entry}:${String(item.problems[problem]?.version)}`,
		}));

/**
 * Where a finding is, from its quotes and its statement, and the names in its statement. A name is what
 * nobody writes by accident: code in backticks, a word such as `exportTrips`, `trip_id` or `nightly()`.
 * Give `path` and lines only for a quote from a file: in a description or a comment the lines count
 * inside that text. The quoted code gives no names: it also has the names of what it calls, and
 * these are often the subject of another finding.
 */
export function placeOf(
	statement: string,
	quotes: readonly { path?: string; line?: number; end?: number }[] = [],
): { where: Where[]; names: string[] } {
	const where: Where[] = quotes.flatMap(({ path, line, end }) =>
		path === undefined
			? []
			: [
					{
						path,
						...(line === undefined ? {} : { line }),
						...(end === undefined ? {} : { end }),
					},
				],
	);
	for (const { groups } of statement.matchAll(
		/(?<path>[\w.@-]+(?:\/[\w.@-]+)+\.[a-z]\w*)(?:(?::|,? lines? )(?<line>\d+))?/giu,
	)) {
		const path = groups?.path ?? "";
		const line = groups?.line === undefined ? undefined : Number(groups.line);
		if (
			!where.some((one) => one.path === path && (line === undefined || covers(one, path, line)))
		) {
			where.push({ path, ...(line === undefined ? {} : { line }) });
		}
	}
	const compound = /[a-z][a-z0-9]*[A-Z]\w*|[A-Z][a-z0-9]+[A-Z]\w*|[A-Za-z0-9]+_\w+/gu;
	const names = [
		...[...statement.matchAll(/`(?<name>[^`\s]+)`|\b(?<call>\w+)\(\)/gu)].map(({ groups }) =>
			(groups?.name ?? groups?.call ?? "").replace(/\(\)$/u, ""),
		),
		...(statement.match(compound) ?? []),
	];
	return { where, names: [...new Set(names)].filter((name) => name !== "") };
}

const fileOf = (path: string) => path.slice(path.lastIndexOf("/") + 1);
const marksOf = (problem: Problem) =>
	new Set([...(problem.where ?? []).map((where) => fileOf(where.path)), ...(problem.names ?? [])]);
const covers = (where: Where, path: string, from: number, to = from) =>
	where.path === path &&
	where.line !== undefined &&
	from <= (where.end ?? where.line) &&
	to >= where.line;
const hasWord = (text: string, word: string) =>
	word !== "" &&
	new RegExp(`(?<![\\p{L}\\p{N}_])${RegExp.escape(word)}(?![\\p{L}\\p{N}_])`, "u").test(text);
/**
 * Whether a text is about a problem: it stands at its lines or names them, or it has a name of it.
 * Only what no other open problem of the item shares counts. Undefined: there is no such thing,
 * so the text cannot show it.
 */
export function isAbout(
	item: Item,
	problem: Problem,
	text: string,
	anchor?: Where,
): boolean | undefined {
	const others = Object.values(item.problems).filter(
		(other) => other.id !== problem.id && other.state === "open",
	);
	const marks = [...marksOf(problem)].filter(
		(mark) => !others.some((other) => marksOf(other).has(mark)),
	);
	const places = (problem.where ?? []).filter(
		({ path, line, end }) =>
			line !== undefined &&
			!others.some((other) => (other.where ?? []).some((where) => covers(where, path, line, end))),
	);
	if (marks.length === 0 && places.length === 0) {
		return undefined;
	}
	const named = [...text.matchAll(/(?:\blines? |\bL|:)(?<line>\d+)/giu)].map((match) =>
		Number(match.groups?.line),
	);
	return (
		marks.some(
			(mark) => hasWord(text, mark) || (anchor !== undefined && fileOf(anchor.path) === mark),
		) ||
		places.some((where) => {
			const here = anchor?.path === where.path;
			const lines = here || hasWord(text, fileOf(where.path)) ? named : [];
			return (
				(here && anchor.line !== undefined && covers(where, where.path, anchor.line, anchor.end)) ||
				lines.some((line) => covers(where, where.path, line))
			);
		})
	);
}
/** A text that stands at a place of the work, next to the text of the whole comment. */
export interface Placed {
	text: string;
	anchor: Where;
}
/**
 * The parts of a comment that are about the problem of an entry. The claim to tell it holds only
 * if there is one.
 */
function tells(
	item: Item,
	request: {
		text: string;
		notes?: readonly Placed[];
		words?: Readonly<Record<string, string>>;
	},
	key: string,
) {
	const problem = item.problems[item.entries[key]?.problem ?? ""];
	if (problem === undefined) {
		return [];
	}
	const words = request.words?.[key]?.trim() ?? "";
	const again = Object.entries(request.words ?? {}).some(
		([other, theirs]) => other !== key && theirs.trim() === words,
	);
	const parts: { name: string; text: string; anchor?: Where }[] = [
		{ name: "summary", text: request.text },
		...(request.notes ?? []).map((note, at) => ({ name: `n${String(at)}`, ...note })),
	];
	return parts
		.filter(
			({ text, anchor }) =>
				isAbout(item, problem, text, anchor) ?? (words !== "" && !again && text.includes(words)),
		)
		.map(({ name }) => name);
}

/**
 * The door. It saves the intent and claims the entries, or refuses with the news.
 * The same key a second time returns the first answer.
 */
export function send(
	item: Item,
	request: {
		key: string;
		by: string;
		kind: Intent["kind"];
		covers: readonly string[];
		dependsOn: readonly Touch[];
		seen: number;
		text: string;
		/** What stands at a place of the work, sent together with the text. */
		notes?: readonly Placed[];
		/** For each entry whose problem has no place or name of its own: the words of the text that tell it. */
		words?: Readonly<Record<string, string>>;
	},
): Ok<{ intent: Intent }> | Refusal {
	const known = item.intents[request.key];
	if (known !== undefined) {
		return known.state === "notAttempted"
			? refuse(item, "stale")
			: { ok: true, n: item.n, intent: known };
	}
	for (const key of request.covers) {
		const entry = item.entries[key];
		if (entry === undefined) {
			return refuse(item, "unknown");
		}
		if (entry.place !== "work" || request.by !== item.writer) {
			return refuse(item, "notYours");
		}
		const free =
			request.kind === "tell"
				? entry.state === "planned"
				: entry.state === "said" && entry.owes === true;
		if (!free) {
			return refuse(item, entry.elsewhere === true ? "told" : "held");
		}
		if (request.kind === "tell" && waitsForQuiet(item, entry)) {
			return refuse(item, "quiet");
		}
	}
	const news = unseen(
		item,
		request.by,
		request.seen,
		touchesOf(item, request.covers, request.dependsOn),
	);
	const passed = item.pass[request.by];
	const stopping = news.filter(
		(one) =>
			one.stops === "always" ||
			(one.stops === "once" && (passed === undefined || request.seen < passed)),
	);
	if (stopping.length > 0) {
		item.pass[request.by] = item.n;
		return refuse(item, "stale", since(item, request.by, request.seen));
	}
	const parts = request.covers.map((key) =>
		request.kind === "tell" ? tells(item, request, key) : [],
	);
	if (request.kind === "tell" && parts.some((some) => some.length === 0)) {
		return refuse(item, "notInText");
	}
	item.pass = Object.fromEntries(Object.entries(item.pass).filter(([by]) => by !== request.by));
	const intent: Intent = {
		key: request.key,
		by: request.by,
		kind: request.kind,
		seen: request.seen,
		covers: [...request.covers],
		parts,
		dependsOn: [...request.dependsOn],
		state: "saved",
	};
	item.intents[request.key] = intent;
	for (const key of request.covers) {
		const entry = item.entries[key];
		if (entry) {
			entry.state = "saying";
			entry.held = request.key;
			if (request.kind === "tell") {
				claim(item, entry);
			}
		}
	}
	arrive(item, {
		id: `intent:${request.key}`,
		what: "being said",
		touches: request.covers.map((key) => `entry:${key}`),
		stops: "never",
		by: request.by,
	});
	return { ok: true, n: item.n, intent };
}

/**
 * The sender asks before each try to reach the tool, also the first.
 *
 * Before the first try, news that stops always and arrived after the intent was saved ends the
 * intent; its entries are free again. After a try the comment may still land, so the intent
 * ends only when the tool says that it is absent for sure: the integration declares after which
 * time a call cannot land any more. Until then a repeat goes out only on the state it was decided
 * on, and only if the tool recognizes the repeat by its marker.
 */
export function attempt(
	item: Item,
	key: string,
	tried?: { absent: "so far" | "for sure"; marker: boolean },
): { go: boolean; intent?: Intent } {
	const intent = item.intents[key];
	if (intent === undefined || (intent.state !== "saved" && intent.state !== "attempting")) {
		return { go: false, intent };
	}
	const news = unseen(
		item,
		intent.by,
		intent.seen,
		touchesOf(item, intent.covers, intent.dependsOn),
	);
	const stale = news.some((one) => one.stops === "always");
	const landed = intent.state === "attempting" && tried?.absent !== "for sure";
	if (stale && !landed) {
		release(item, intent);
		arrive(item, { id: `ended:${key}`, what: "not sent", touches: [], stops: "never" });
		return { go: false, intent };
	}
	if (stale || (landed && tried?.marker !== true)) {
		return { go: false, intent };
	}
	intent.state = "attempting";
	return { go: true, intent };
}

/** The tool refused the comment and wrote nothing. Its entries are free again, with the reason. */
export function failed(item: Item, key: string, reason: string) {
	const intent = item.intents[key];
	if (intent === undefined || (intent.state !== "saved" && intent.state !== "attempting")) {
		return item.n;
	}
	release(item, intent);
	intent.state = "failed";
	intent.reason = reason;
	for (const entryId of intent.covers) {
		const entry = item.entries[entryId];
		if (entry?.state === "planned") {
			entry.reason = reason;
		}
	}
	return arrive(item, {
		id: `failed:${key}`,
		what: `the tool refused the text: ${reason}`,
		touches: intent.covers.map((entryId) => `entry:${entryId}`),
		stops: "once",
	});
}

/**
 * The sender stopped looking and nobody could prove what the try did. The entries stay held,
 * because a second comment is worse than a late one. A person who looks decides with `settle`;
 * a receipt that still arrives decides it too.
 */
export function uncertain(item: Item, key: string) {
	const intent = item.intents[key];
	// After a restore of the database, the send can be saved without its try.
	if (intent?.state !== "attempting" && intent?.state !== "saved") {
		return item.n;
	}
	intent.state = "uncertain";
	for (const entryId of intent.covers) {
		const entry = item.entries[entryId];
		if (entry?.held === key) {
			entry.unsure = true;
		}
	}
	return arrive(item, {
		id: `uncertain:${key}`,
		what: "not proven that the text was sent",
		touches: intent.covers.map((entryId) => `entry:${entryId}`),
		stops: "once",
	});
}
export function settle(item: Item, key: string, sent: boolean) {
	const intent = item.intents[key];
	if (intent?.state !== "uncertain") {
		return item.n;
	}
	if (sent) {
		return receipt(item, key, "seen by a person");
	}
	release(item, intent);
	return arrive(item, {
		id: `settled:${key}`,
		what: "a person saw that the text was not sent",
		touches: intent.covers.map((entryId) => `entry:${entryId}`),
		stops: "once",
	});
}

/**
 * The tool confirmed the comment. A result that changed meanwhile leaves the correction owed. An
 * entry is free again if the tool did not take any of the parts that tell it.
 */
export function receipt(item: Item, key: string, native: string, missing: readonly string[] = []) {
	const intent = item.intents[key];
	if (intent === undefined || intent.state === "confirmed") {
		return item.n;
	}
	const unexpected = intent.state === "notAttempted" || intent.state === "failed";
	intent.state = "confirmed";
	intent.receipt = native;
	if (unexpected) {
		// The tool was declared to be past the time in which a call can land, and it landed.
		// The plan has moved on, so the writer of the place removes the comment.
		return arrive(item, {
			id: `receipt:${key}`,
			what: "sent after all",
			touches: intent.covers.map((entryId) => `entry:${entryId}`),
			stops: "always",
		});
	}
	for (const [at, entryId] of intent.covers.entries()) {
		const entry = item.entries[entryId];
		if (entry === undefined || entry.held !== key) {
			continue;
		}
		delete entry.held;
		delete entry.unsure;
		const parts = intent.parts[at] ?? [];
		if (parts.length > 0 && parts.every((part) => missing.includes(part))) {
			reopen(item, entry);
			if (entry.state === "planned") {
				entry.reason = "the tool did not take this part of the comment";
			}
			continue;
		}
		entry.state = "said";
		tell(item, entry, intent.kind, native, intent.seen);
	}
	return arrive(item, {
		id: `receipt:${key}`,
		what: "said",
		touches: intent.covers.map((entryId) => `entry:${entryId}`),
		stops: "never",
		by: intent.by,
	});
}
function tell(item: Item, entry: Entry, kind: Intent["kind"], native: string, decidedAt: number) {
	// The result changed again after this text was decided: the correction is still owed.
	const later =
		item.problems[entry.problem]?.state !== "repaired" &&
		item.news.some(
			(news) =>
				news.n > decidedAt &&
				news.stops === "always" &&
				news.touches.includes(`result:${entry.problem}`),
		);
	if (kind === "takeBack") {
		entry.tookBack = true;
	} else {
		entry.receipt = native;
	}
	if (later) {
		entry.owes = true;
	} else {
		delete entry.owes;
	}
}

/**
 * A Mentor takes private entries before it talks about them. Taking returns the token that
 * its standing answer confirms. A problem that changed after it was told is taken to correct it.
 */
export function take(
	item: Item,
	by: string,
	token: string,
	keys: string[],
	/** The person asked about it in this turn, so a second voice is an answer. */
	asked = false,
): Ok<{ token: string; takeBack: string[] }> | Refusal {
	const takeBack: string[] = [];
	for (const key of keys) {
		const entry = item.entries[key];
		if (entry === undefined) {
			return refuse(item, "unknown");
		}
		if (entry.place !== "private" || writerOf(item, entry) !== by) {
			return refuse(item, "notYours");
		}
		if (entry.held === token) {
			continue;
		}
		if (entry.state === "said" && entry.owes) {
			takeBack.push(key);
		} else if (entry.elsewhere === true) {
			if (!asked) {
				return refuse(item, "told");
			}
		} else if (entry.state !== "planned") {
			return refuse(item, "held");
		} else if (!asked && waitsForQuiet(item, entry)) {
			return refuse(item, "quiet");
		}
	}
	for (const key of keys) {
		const entry = item.entries[key];
		if (entry === undefined || entry.held === token) {
			continue;
		}
		const correction = entry.state === "said";
		entry.state = "saying";
		entry.held = token;
		if (!correction) {
			claim(item, entry);
		}
		arrive(item, {
			id: `taken:${key}:${token}`,
			what: "being said privately",
			touches: [`entry:${key}`],
			stops: "never",
			by,
		});
	}
	return { ok: true, n: item.n, token, takeBack };
}

/**
 * The Mentor's answer stands with this text, or it never came (no text). A point that the answer
 * is not about is free again. A second call changes nothing.
 */
export function spoken(item: Item, by: string, token: string, text?: string) {
	for (const [key, entry] of Object.entries(item.entries)) {
		if (entry.held !== token || writerOf(item, entry) !== by) {
			continue;
		}
		delete entry.held;
		const correction = entry.receipt !== undefined;
		if (text === undefined) {
			if (correction) {
				entry.state = "said";
			} else {
				reopen(item, entry);
			}
			continue;
		}
		const problem = item.problems[entry.problem];
		if (!correction && problem !== undefined && isAbout(item, problem, text) === false) {
			reopen(item, entry);
			if (entry.state === "planned") {
				entry.reason = "the answer was not about it";
			}
			continue;
		}
		entry.state = "said";
		tell(
			item,
			entry,
			correction ? "takeBack" : "tell",
			token,
			item.arrived[`taken:${key}:${token}`] ?? item.n,
		);
		arrive(item, {
			id: `spoken:${token}:${key}`,
			what: "said privately",
			touches: [`entry:${key}`],
			stops: "never",
			by,
		});
	}
	return item.n;
}

/** The entries that a session holds. A Mentor that restarts asks this and frees what it did not say. */
export function held(item: Item, by: string) {
	return Object.entries(item.entries)
		.filter(([, entry]) => entry.state === "saying" && writerOf(item, entry) === by)
		.map(([key, entry]) => ({ key, token: entry.held }));
}

/** A session ended or failed for good. What it held is free; what only it could tell is closed with the reason. */
export function ended(item: Item, session: string) {
	if (item.gone[session]) {
		return item.n;
	}
	item.gone[session] = true;
	for (const entry of Object.values(item.entries)) {
		if (entry.place !== "private" || writerOf(item, entry) !== session) {
			continue;
		}
		if (entry.state === "planned" || entry.state === "saying") {
			const taken = entry.state === "saying";
			delete entry.held;
			entry.state = "closed";
			entry.reason = "the Mentor ended";
			if (taken) {
				freeAgain(item, otherPlace(item, entry));
			}
		}
		delete entry.owes;
	}
	item.advice = item.advice.filter((advice) => advice.mentor !== session);
	return arrive(item, {
		id: `ended:${session}`,
		what: "session ended",
		touches: [],
		stops: "never",
	});
}

/** The news on an intent's own ground that arrived after its sender decided: "this arrived after you wrote". */
export function after(item: Item, key: string) {
	const intent = item.intents[key];
	return intent === undefined
		? []
		: unseen(item, intent.by, intent.seen, touchesOf(item, intent.covers, intent.dependsOn));
}

/** What runs, what is open and what was said on the item, as every session on it sees it. */
export function picture(item: Item) {
	const entries = Object.entries(item.entries).map(([key, entry]) => ({ key, ...entry }));
	return {
		n: item.n,
		revision: item.revision,
		problems: Object.values(item.problems),
		open: entries.filter(
			(entry) => entry.state === "planned" || entry.state === "saying" || entry.owes,
		),
		said: entries.filter((entry) => entry.state === "said"),
		closed: entries.filter((entry) => entry.state === "closed"),
		advice: item.advice,
	};
}
