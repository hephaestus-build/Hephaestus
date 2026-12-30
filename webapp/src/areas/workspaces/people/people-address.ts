import { z } from "zod";
import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { parseWorkLevels } from "@/integrations/levels/level-kinds";

export const peopleKinds = ["person", "place"] as const;
export const peopleSearch = detailStackSchema(peopleKinds).extend({
	place: z.string().min(1).max(512).optional().catch(undefined),
	q: z.string().max(200).optional().catch(undefined),
});
export function peopleStack(search: unknown) {
	return parseWorkLevels(
		peopleSearch.parse(search).detail,
		peopleKinds,
		(entry) => entry.id.length <= 512,
	);
}

export function workAddress(
	workspaceSlug: string,
	{ place, person }: { place?: string; person?: string },
) {
	const params = new URLSearchParams({ view: "people" });
	if (place !== undefined) {
		params.set("place", place);
	}
	if (person !== undefined) {
		params.set("person", person);
	}
	return `/w/${encodeURIComponent(workspaceSlug)}/work?${params}`;
}
