import type { ProviderReference, WorkNoun } from "@/api/types.gen";
import { toolByProvider, tools } from "@/integrations/tools";
import { isVisibleReference } from "@/lib/item-reference";
import { andList, capitalise } from "@/lib/text";

export const teamNames = tools.flatMap(({ nouns }) => nouns?.get("scm.team") ?? []);
const singular = teamNames.map(({ one }) => one);
const collective = {
	one: new Intl.ListFormat("en-GB", { type: "disjunction" }).format(singular),
	many: andList.format(teamNames.map(({ many }) => many)),
};
export const teamSetupLabel = `${capitalise(andList.format(singular))} setup`;

/** A heading without a known source must cover both kinds of membership. */
export function teamNoun(references: readonly ProviderReference[]): WorkNoun {
	const names = new Set<WorkNoun>();
	for (const reference of references) {
		if (isVisibleReference(reference)) {
			names.add(
				toolByProvider.get(reference.origin.provider)?.nouns?.get("scm.team") ?? collective,
			);
		}
	}
	return names.size === 1 ? ([...names][0] ?? collective) : collective;
}
