import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { listWorkspaceGitLabProjectsOptions } from "@/api/@tanstack/react-query.gen";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { nonEmpty } from "@/lib/search-params";

import { facetStatus, type ToolFilterProps } from "@/modules/context/queries/work/tool-filter";

const NONE: readonly string[] = [];

/** The GitLab projects whose work the page shows. The list loads as it opens, or to name the chosen ones. */
export function ProjectFilterContainer({
	workspaceSlug,
	selected = NONE,
	onChange,
}: ToolFilterProps) {
	const [opened, setOpened] = useState(false);
	const projects = useQuery({
		...listWorkspaceGitLabProjectsOptions({ path: { workspaceSlug } }),
		enabled: opened || selected.length > 0,
	});
	return (
		<FacetMultiSelect
			title="Project"
			size="sm"
			options={(projects.data ?? []).map(({ id, name, path }) => ({
				value: id,
				label: name,
				// Projects of two groups can have one name.
				description: path,
			}))}
			selected={selected}
			onChange={(next) => onChange(nonEmpty(next))}
			status={facetStatus(projects.status, "projects")}
			onOpen={() => {
				setOpened(true);
				if (projects.isError) {
					void projects.refetch();
				}
			}}
			emptyLabel="No projects yet"
			unknownLabel={projects.isPending ? "Loading…" : "Unknown project"}
		/>
	);
}
