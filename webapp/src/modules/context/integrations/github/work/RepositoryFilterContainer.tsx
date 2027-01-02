import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { listGitHubRepositoriesOptions } from "@/api/@tanstack/react-query.gen";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { nonEmpty } from "@/lib/search-params";

import { facetStatus, type ToolFilterProps } from "@/modules/context/queries/work/tool-filter";

const NONE: readonly string[] = [];

/** `atlas/web` of `https://github.com/atlas/web`. */
const pathOf = (url: string) => new URL(url).pathname.slice(1);

/** The GitHub repositories whose work the page shows. The list loads as it opens, or to name the chosen ones. */
export function RepositoryFilterContainer({
	workspaceSlug,
	selected = NONE,
	onChange,
}: ToolFilterProps) {
	const [opened, setOpened] = useState(false);
	const repositories = useQuery({
		...listGitHubRepositoriesOptions({ path: { workspaceSlug } }),
		enabled: opened || selected.length > 0,
	});
	return (
		<FacetMultiSelect
			title="Repository"
			size="sm"
			options={(repositories.data ?? []).map(({ id, name, server, url }) => ({
				value: id,
				label: name,
				// Repositories of two owners can have one name.
				description: url === undefined ? server : pathOf(url),
			}))}
			selected={selected}
			onChange={(next) => onChange(nonEmpty(next))}
			status={facetStatus(repositories.status, "repositories")}
			onOpen={() => {
				setOpened(true);
				if (repositories.isError) {
					void repositories.refetch();
				}
			}}
			emptyLabel="No repositories yet"
			unknownLabel={repositories.isPending ? "Loading…" : "Unknown repository"}
		/>
	);
}
