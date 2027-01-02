import type { ManagedLearningEntry } from "@/api/types.gen";
import type { FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import type { FacetSource } from "./facet-source";

export interface PracticeFacetOption extends FacetOption {
	archived?: boolean;
}

/** One practice of Learning, as the lists of Reviews read it. */
export type CurrentPractice = Pick<ManagedLearningEntry, "key" | "name" | "state">;

export function practiceFacetOptions(
	practices: readonly CurrentPractice[] | undefined,
): PracticeFacetOption[] {
	return (practices ?? []).map(({ key, name, state }) => ({
		value: key,
		label: name,
		archived: state === "ARCHIVED",
	}));
}

/** The practices of the shared scope, for every tab under Practice reviews. */
export function practiceFacet({
	data,
	status,
}: {
	data: readonly CurrentPractice[] | undefined;
	status: FacetSource["status"];
}): FacetSource<PracticeFacetOption> {
	return { options: practiceFacetOptions(data), status };
}
