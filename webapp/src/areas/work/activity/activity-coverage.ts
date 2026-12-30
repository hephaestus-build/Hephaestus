import type { ActivityCoverage, WorkNoun } from "@/api/types.gen";
import { count } from "@/integrations/items/phrasing";
import { formatDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

/**
 * How far back the counts are complete: "History since 3 March 2024 for 12 of 14 repositories", or,
 * while the complete repositories hold no history yet, how many repositories are still incomplete.
 */
export function coverageNote(
	{ since, completeRepositories, totalRepositories }: ActivityCoverage,
	noun: WorkNoun,
): string | undefined {
	const incomplete = totalRepositories - completeRepositories;
	if (totalRepositories === 0 || (since === undefined && incomplete === 0)) {
		return undefined;
	}
	const total = count(totalRepositories, noun);
	if (since === undefined) {
		if (totalRepositories === 1) {
			return `The history of this ${noun.one} is not complete yet, so the counts can be low.`;
		}
		const which =
			completeRepositories === 0 ? `the ${total}` : `${formatNumber(incomplete)} of ${total}`;
		return `The history of ${which} is not complete yet, so the counts can be low.`;
	}
	return `History since ${formatDate(since)} for ${formatNumber(completeRepositories)} of ${total}.`;
}
