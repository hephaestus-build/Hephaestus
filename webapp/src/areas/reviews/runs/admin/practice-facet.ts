import type { Practice } from "@/api/types.gen";
import type { FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import type { FacetSource } from "./facet-source";

interface NamedGroup {
	slug: string;
	name: string;
}

export function groupFacetOptions(groups: readonly NamedGroup[] | undefined): FacetOption[] {
	return (groups ?? []).map((group) => ({ value: group.slug, label: group.name }));
}

export interface PracticeFacetOption extends FacetOption {
	groupSlug?: string;
	turnedOff?: boolean;
}

type FacetPractice = Pick<Practice, "slug" | "groupSlug" | "currentVersion" | "feedbackMode">;

export function practiceFacetOptions(
	practices: readonly FacetPractice[] | undefined,
	groups: readonly NamedGroup[] | undefined,
): PracticeFacetOption[] {
	return (practices ?? []).map((practice) => ({
		value: practice.slug,
		label: practice.currentVersion.name ?? practice.slug,
		description: (groups ?? []).find((group) => group.slug === practice.groupSlug)?.name,
		groupSlug: practice.groupSlug ?? undefined,
		turnedOff: practice.feedbackMode.effective === "OFF",
	}));
}

/** One list of the choices that the host read. */
interface Choices<TItem> {
	data: readonly TItem[] | undefined;
	status: FacetSource["status"];
}

/** The options of the shared scope, for every tab under Practice reviews. */
export function scopeFacets({
	groups,
	practices,
}: {
	groups: Choices<NamedGroup>;
	practices: Choices<FacetPractice>;
}): { groups: FacetSource; practices: FacetSource<PracticeFacetOption> } {
	return {
		groups: { options: groupFacetOptions(groups.data), status: groups.status },
		practices: {
			options: practiceFacetOptions(practices.data, groups.data),
			status: practices.status,
		},
	};
}
