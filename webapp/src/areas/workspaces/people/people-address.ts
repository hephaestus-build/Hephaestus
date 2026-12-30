import { z } from "zod";
import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { parseWorkLevels } from "@/integrations/levels/level-kinds";
import { structureKey } from "@/integrations/places/people";

export const peopleKinds = ["person", "place"] as const;

// The router reads `team=42` as a number, and a tool's id is text.
const structureId = z.coerce.string().min(1).max(512).optional().catch(undefined);
export const peopleSearch = detailStackSchema(peopleKinds).extend({
	tool: z.string().min(1).max(32).optional().catch(undefined),
	organization: structureId,
	team: structureId,
	group: structureId,
	q: z.string().max(200).optional().catch(undefined),
});
type PeopleSearch = z.infer<typeof peopleSearch>;

// Each filter belongs to one tool and has that tool's own name.
const FILTERS = [
	{ tool: "GITHUB", noun: "organization" },
	{ tool: "GITHUB", noun: "team" },
	{ tool: "GITLAB", noun: "group" },
] as const;

/** The organization, team or group that the address names, as its key in the page. */
export function chosenIn(search: Pick<PeopleSearch, "tool" | (typeof FILTERS)[number]["noun"]>) {
	const filter = FILTERS.find(
		({ tool, noun }) => search.tool === tool && search[noun] !== undefined,
	);
	const id = filter && search[filter.noun];
	return filter && id !== undefined
		? structureKey(filter.tool.toLowerCase(), filter.noun, id)
		: undefined;
}

/** The address of one organization, team or group. Another tool's filter leaves with the tool. */
export function searchFor(key?: string) {
	for (const { tool, noun } of FILTERS) {
		const prefix = structureKey(tool.toLowerCase(), noun, "");
		if (key?.startsWith(prefix) === true) {
			const id = key.slice(prefix.length);
			// Text that reads as a number would be written in quotes: `team="42"`.
			return { tool, [noun]: String(Number(id)) === id ? Number(id) : id };
		}
	}
	return {};
}

export function peopleStack(search: unknown) {
	return parseWorkLevels(
		peopleSearch.parse(search).detail,
		peopleKinds,
		(entry) => entry.id.length <= 512,
	);
}
