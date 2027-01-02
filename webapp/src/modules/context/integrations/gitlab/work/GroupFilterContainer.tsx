import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { listWorkspaceGitLabGroupsOptions } from "@/api/@tanstack/react-query.gen";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { nonEmpty } from "@/lib/search-params";
import { withoutHidden } from "@/modules/context/queries/work/hidden-places";

import { facetStatus, type ToolFilterProps } from "@/modules/context/queries/work/tool-filter";

const NONE: readonly string[] = [];

/** The GitLab groups whose work the page shows. The list loads as it opens, or to name the chosen ones. */
export function GroupFilterContainer({
	workspaceSlug,
	selected = NONE,
	onChange,
}: ToolFilterProps) {
	const [opened, setOpened] = useState(false);
	const groups = useQuery({
		...listWorkspaceGitLabGroupsOptions({ path: { workspaceSlug } }),
		enabled: opened || selected.length > 0,
	});
	const shown = withoutHidden(groups.data ?? [], ({ parentGroupId }) => parentGroupId);
	return (
		<FacetMultiSelect
			title="Group"
			size="sm"
			options={shown.map(({ id, name, path }) => ({
				value: id,
				label: name,
				// Subgroups of two groups can have one name.
				description: path,
			}))}
			selected={selected}
			onChange={(next) => onChange(nonEmpty(next))}
			status={facetStatus(groups.status, "groups")}
			onOpen={() => {
				setOpened(true);
				if (groups.isError) {
					void groups.refetch();
				}
			}}
			emptyLabel="No groups yet"
			unknownLabel={groups.isPending ? "Loading…" : "Unknown group"}
		/>
	);
}
