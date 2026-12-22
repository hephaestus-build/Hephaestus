/** Where a webapp file goes when its area moves to `src/areas/<area>/`, and the new names of two areas. Deleted with `move-webapp-areas.ts`. */
import path from "node:path";

import { asArray, asRecord, asString, asStringArray, parseJson, readJsonFileSync } from "./json.ts";

/** Holds shared words and the words of one area. The table lists the second kind by module, under the folder that it goes to. */
const VOCABULARY = "practice-vocabulary";
const TABLE = path.resolve(import.meta.dirname, "../webapp-areas-move.json");

const entries = new Map<string, string>();
const words = new Map<string, string>();
for (const [area, kinds] of Object.entries(asRecord(readJsonFileSync(TABLE), TABLE))) {
	for (const [kind, names] of Object.entries(asRecord(kinds, `${TABLE} ${area}`))) {
		for (const name of asStringArray(names, `${TABLE} ${area}.${kind}`)) {
			if (kind === "components" || kind === "hooks" || kind === "lib") {
				entries.set(`${kind}/${name}`, area);
			} else {
				words.set(name, `areas/${area}/${kind}`);
			}
		}
	}
}

const moduleOf = (file: string) =>
	file.replace(/(?:\.(?:test|stories))?(?:\.(?:tsx?|json))?$/u, "");

/** What a person reads as feedback moved again, from `reviews` to `mentor`: each module that moved, by its first place. */
const FEEDBACK = new Map(
	Object.entries({
		hooks: [
			"practice-profile-overview-scope",
			"use-feedback-response-write",
			"use-own-copy-on-the-work",
			"use-practice-group-detail",
			"use-practice-page-feedback",
			"use-practice-profile-overview",
		],
		"practice-profile": [
			"AllPracticeGroupsLevel",
			"FeedbackEmpty",
			"PracticeDetailLevel",
			"PracticeGroupDetailDrawer",
			"PracticePatternLine",
			"PracticeProfilePage",
			"compose-overview",
			"feedback-search",
			"own-copy-on-the-work",
			"practice-feedback-cards",
			"practice-pattern",
		],
		profile: ["ItemFeedbackPage", "ObservationFeedback", "OwnFeedbackList"],
		vocabulary: ["CopyOnTheWork", "copy-commands"],
	}).flatMap(([folder, names]) =>
		names.map((name) => [
			`areas/reviews/${folder}/${name}`,
			`areas/mentor/${folder === "hooks" ? "hooks" : "feedback"}`,
		]),
	),
);

/** The new path of a file or folder below `webapp/src`, or the same path when it stays. */
export function areaPath(file: string): string {
	const first = firstAreaPath(file);
	const folder = FEEDBACK.get(moduleOf(first));
	return folder === undefined ? first : `${folder}/${path.posix.basename(first)}`;
}

function firstAreaPath(file: string): string {
	const [tree = "", ...rest] = file.split("/");
	if (tree === "components" && rest[0] === VOCABULARY) {
		const name = rest.slice(1).join("/");
		const folder = words.get(moduleOf(name));
		return folder === undefined ? file : `${folder}/${name}`;
	}
	if (tree === "components") {
		const depth = rest[0] === "admin" ? 2 : 1;
		const folder = rest.slice(0, depth).join("/");
		const area = entries.get(`components/${folder}`);
		if (area === undefined || area === "base") {
			return file;
		}
		// The folder with the area's own name becomes the area's root.
		return ["areas", area, ...(folder === area ? [] : [folder]), ...rest.slice(depth)].join("/");
	}
	if (tree === "hooks" || tree === "lib") {
		const area = entries.get(`${tree}/${moduleOf(rest.join("/"))}`);
		return area === undefined || area === "base" ? file : ["areas", area, file].join("/");
	}
	return file;
}

const RENAMED = new Map([
	["conversation", "mentor"],
	["teams", "workspaces"],
]);
/** The words moved to the module that they imported, so these are no debt. */
const GONE = new Set([
	"base>reviews:RecordTable>review-groups",
	"base>reviews:coverage-mark-defs>coverage-tree",
	"base>reviews:delivery-family-defs.test>review-outcomes",
	"base>reviews:feedback-send-defs.test>fixtures",
]);

const inNewNames = (text: string) =>
	text.replaceAll(
		/(?<![\w/-])(?:conversation|teams)(?=$|[>:]| uses| in,|\.$)/gu,
		(name) => RENAMED.get(name) ?? name,
	);

/** An id names its areas before the colon. A module after it can have the old name of an area. */
const idInNewNames = (id: string) => id.replace(/^[^:]+/u, (areas) => inNewNames(areas));

/**
 * The debt list of the area check as the move leaves it: with the new area names and without what the move
 * settles. The check reads the base's list through this too, so nothing else can be added to it.
 * A list that has the new names already stays as it is.
 */
export function inAreaDebt(text: string): string {
	const debts = asArray(parseJson(text), "area debt");
	const isMoved = debts.every((value) => {
		const id = asString(asRecord(value, "area debt entry").id, "id");
		return idInNewNames(id) === id;
	});
	if (isMoved) {
		return text;
	}
	const kept = debts
		.map((value) => {
			const entry = asRecord(value, "area debt entry");
			return {
				id: idInNewNames(asString(entry.id, "id")),
				owner: inNewNames(asString(entry.owner, "owner")),
				reason: inNewNames(asString(entry.reason, "reason")),
				removeWhen: inNewNames(asString(entry.removeWhen, "removeWhen")),
			};
		})
		.filter(({ id }) => !GONE.has(id));
	return JSON.stringify(
		kept.toSorted((a, b) => (a.id < b.id ? -1 : 1)),
		null,
		"\t",
	);
}

/** Each `src/areas/…`, `src/components/…`, `src/hooks/…` and `src/lib/…` in a text, at its new place. */
export function inAreaPaths(text: string): string {
	return text.replaceAll(
		/(?<root>@\/|(?<![\w/.-])(?:webapp\/)?src\/)(?<file>(?:areas|components|hooks|lib)\/[\w$./-]*[\w$])/gu,
		(whole: string, root: string, file: string) => {
			const moved = areaPath(file);
			return moved === file ? whole : `${root}${moved}`;
		},
	);
}
