import type { Tool, WorkType } from "@/api/types.gen";
import type { FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import { workTypeOfKind } from "@/domain/integrations/registry";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { capitalise } from "@/lib/text";

import type { WorkRole, WorkSearch } from "@/modules/context/queries/activity/activity-search";
import { toolKey } from "./work-address";
import { WORK_STATUSES } from "./work-question";

export type WorkTypeTool = Pick<Tool, "key" | "name"> & {
	types: readonly Pick<WorkType, "kind" | "name" | "statuses">[];
};

export interface WorkFilterChoices {
	types: { value: string; label: string; kind: string; provider: string }[];
	/** The statuses of the one type that the page shows. The words of a status differ by type. */
	statuses: FacetOption[];
	roles: { value: WorkRole; label: string }[];
}

const ROLES = [
	{ value: "author", label: "Author" },
	{ value: "assignee", label: "Assignee" },
] as const satisfies WorkFilterChoices["roles"];

const REVIEW_ROLES = [
	{ value: "reviewer", label: "Review requested" },
	{ value: "reviewed", label: "Reviewed" },
] as const satisfies WorkFilterChoices["roles"];

const LISTED = new Set<string>(WORK_STATUSES);

/** The statuses of a type that the list of work takes, in the order and the words of its tool. */
export function listedStatuses({ statuses }: Pick<WorkType, "statuses">) {
	return statuses.filter(({ code }) => LISTED.has(code));
}

/**
 * What the filters of the bar offer for an address: the types of work that its tools list, the
 * statuses of the one type, and the roles that a person has in stored work. A part of work, such
 * as a review or a file, is no type here.
 */
export function workFilterChoices(
	tools: readonly WorkTypeTool[],
	search: Pick<WorkSearch, "tool" | "type">,
): WorkFilterChoices {
	const offered = tools
		.filter(({ key }) => search.tool === undefined || search.tool.includes(toolKey(key)))
		.flatMap((tool) =>
			tool.types
				.filter(({ kind }) => workTypeOfKind(kind) !== undefined)
				.map((type) => ({
					...type,
					statuses: listedStatuses(type),
					tool,
					label: capitalise(type.name.many),
				})),
		);
	const chosen = offered.filter(({ kind }) => search.type?.includes(kind) === true);
	const shown = search.type === undefined ? offered : chosen;
	// Only stored work has a status, and only it says who has which role.
	const stored = shown.filter(({ statuses }) => statuses.length > 0);
	const reviewed = stored.some(
		({ kind }) => kind === ITEM_KIND.pullRequest || kind === ITEM_KIND.mergeRequest,
	);
	const [one, ...more] = shown;
	return {
		types: offered.map(({ kind, label, tool }) => ({
			value: kind,
			// Two tools can have one word for a type, such as "Issues".
			label: offered.some((other) => other.kind !== kind && other.label === label)
				? `${label} (${tool.name})`
				: label,
			kind,
			provider: tool.key,
		})),
		statuses:
			one !== undefined && more.length === 0
				? one.statuses.map(({ code, label }) => ({ value: code, label }))
				: [],
		roles: stored.length === 0 ? [] : [...ROLES, ...(reviewed ? REVIEW_ROLES : [])],
	};
}
