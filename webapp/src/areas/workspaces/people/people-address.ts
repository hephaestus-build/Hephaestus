import { z } from "zod";
import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { parseWorkLevels } from "@/integrations/levels/level-kinds";

const kinds = ["person", "place"] as const;
export const peopleSearch = detailStackSchema(kinds).extend({
	where: z.string().min(1).max(512).optional().catch(undefined),
	q: z.string().max(200).optional().catch(undefined),
});
export function peopleStack(search: unknown) {
	return parseWorkLevels(
		peopleSearch.parse(search).detail,
		kinds,
		(entry) => entry.id.length <= 512,
	);
}

export function workAddress(
	workspaceSlug: string,
	{ where, person }: { where?: string; person?: string },
) {
	const params = new URLSearchParams({ view: "workspace", list: "people" });
	if (where !== undefined) {
		params.set("where", where);
	}
	if (person !== undefined) {
		params.set("who", person);
	}
	return `/w/${encodeURIComponent(workspaceSlug)}/work?${params}`;
}
