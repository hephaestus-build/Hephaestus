import { z } from "zod";
import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { parseWorkLevels } from "@/domain/items/levels/level-kinds";
import { structureKey } from "@/domain/people/structure";
import { hasText } from "@/lib/text";

export const peopleKinds = ["person", "structure"] as const;

// The router reads `team=42` as a number and writes text that reads as a number in quotes.
// So the address keeps the number, and `chosenIn` makes it the text that a tool's id is.
const structureId = z
	.union([z.string().min(1).max(512), z.number()])
	.optional()
	.catch(undefined);
/** What is not set up for some people. Each names a list that the address can open. */
export const PEOPLE_EXCEPTIONS = ["accounts-without-member", "members-without-account"] as const;
export type PeopleException = (typeof PEOPLE_EXCEPTIONS)[number];

export const peopleSearch = detailStackSchema(peopleKinds).extend({
	tool: z.string().min(1).max(32).optional().catch(undefined),
	organization: structureId,
	team: structureId,
	group: structureId,
	q: z.string().max(200).optional().catch(undefined),
	show: z.enum(PEOPLE_EXCEPTIONS).optional().catch(undefined),
});
type PeopleSearch = z.infer<typeof peopleSearch>;

// Each filter belongs to one tool and has that tool's own name.
const FILTERS = [
	{ tool: "GITHUB", noun: "organization" },
	{ tool: "GITHUB", noun: "team" },
	{ tool: "GITLAB", noun: "group" },
] as const;

/** The part of the address that names one organization, team or group of a tool. */
export type StructureSearch = Pick<PeopleSearch, "tool" | (typeof FILTERS)[number]["noun"]>;

/** The organization, team or group that the address names, as its key in the page. */
export function chosenIn(search: StructureSearch) {
	const filter = FILTERS.find(
		({ tool, noun }) => search.tool === tool && search[noun] !== undefined,
	);
	const id = filter && search[filter.noun];
	return filter && id !== undefined
		? structureKey(filter.tool.toLowerCase(), filter.noun, String(id))
		: undefined;
}

/** The address of one organization, team or group. Another tool's filter leaves with the tool. */
export function searchFor(key?: string) {
	for (const { tool, noun } of FILTERS) {
		const prefix = structureKey(tool.toLowerCase(), noun, "");
		if (key?.startsWith(prefix) === true) {
			const id = key.slice(prefix.length);
			// The number that the router would read from `team=42`, or it writes `team="42"`.
			return { tool, [noun]: String(Number(id)) === id ? Number(id) : id };
		}
	}
	return {};
}

// People and its Manage page both narrow by the words of the search and by a GitHub team, which both
// name by the id of one read. The rest of an address belongs to one of the two pages.
const kept = (q: string | undefined) => (hasText(q) ? q : undefined);

/** The search of the Manage page that keeps what People is narrowed to. */
export function manageSearchOf(search: unknown) {
	const view = peopleSearch.parse(search);
	const onTeam = chosenIn(view)?.startsWith(structureKey("github", "team", "")) === true;
	return { q: kept(view.q), team: onTeam ? view.team : undefined };
}

const manageSearch = z.object({
	q: z.coerce.string().max(200).optional().catch(undefined),
	team: structureId,
});

/** The search of People that keeps what its Manage page is narrowed to. */
export function viewSearchOf(search: unknown) {
	const { q, team } = manageSearch.parse(search);
	// The Manage page names no team as "all". Its own links leave that out of the address.
	const chosen = team === undefined || team === "all" ? undefined : String(team);
	return {
		q: kept(q),
		...searchFor(chosen === undefined ? undefined : structureKey("github", "team", chosen)),
	};
}

export function peopleStack(search: unknown) {
	return parseWorkLevels(
		peopleSearch.parse(search).detail,
		peopleKinds,
		(entry) => entry.id.length <= 512,
	);
}
