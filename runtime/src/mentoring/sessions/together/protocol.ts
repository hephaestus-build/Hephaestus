/** What a piece of news touches: `revision`, `problem:<problem>`, `thread:<id>`, `quiet:<person>` (only in `dependsOn`), `person:<person>` who wrote, `entry:<key>`. */
export type Touch = string;
/** `always`: it makes a text wrong or not allowed. `once`: it is one more voice. `never`: it is only known. */
export type Stops = "always" | "once" | "never";
/** What happens in private is news to no other session. */
export interface News {
	n: number;
	what: string;
	touches: Touch[];
	stops: Stops;
	/** The shared session, if it caused it. News never stops its own author. */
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
	/** For the person of this session only. Nobody may tell it to them on the work, where others read it. */
	personal?: true;
	/** Severity MAJOR or CRITICAL. A private talk does not close it on the work, and quiet does not delay it there. */
	serious?: true;
	/** Something that the person did well. It never starts a text: it stands beside another point, or answers them. */
	strength?: true;
	/** Where it is, and the names in it: of a function, a column, a heading. They show whether a text is about it. */
	where?: Where[];
	names?: string[];
	state: "open" | "repaired" | "withdrawn" | "lapsed";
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
	/** The saved intent (work) or the token of the personal session that took it (private). */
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
	/** The kind of the reason, for a serious finding that the shared session left out. */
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
export interface Refusal {
	ok: false;
	reason:
		| "stale"
		| "held"
		| "notYours"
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
export const staysOnTheWork = (item: { problems: Record<string, Problem> }, entry: Entry) =>
	entry.place === "work" && item.problems[entry.problem]?.serious === true;
/**
 * The serious findings that a shared session neither said nor left out. When it wants to end its turn
 * with one, it is reminded first. The same finding in the same version has the same `key`, so it is
 * reminded once, also after a restart.
 */
export const unsaid = (item: {
	entries: Record<string, Entry>;
	problems: Record<string, Problem>;
}) =>
	Object.entries(item.entries)
		.filter(([, entry]) => entry.state === "planned" && staysOnTheWork(item, entry))
		.map(([entry, { problem }]) => ({
			entry,
			key: `unsaid:${entry}:${String(item.problems[problem]?.version)}`,
		}));
/** A text that stands at a place of the work, next to the text of the whole comment. */
export interface Placed {
	text: string;
	anchor: Where;
}
