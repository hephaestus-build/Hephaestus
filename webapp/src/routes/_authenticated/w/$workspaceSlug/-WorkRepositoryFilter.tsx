import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { listGitHubRepositoriesOptions } from "@/api/@tanstack/react-query.gen";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { nonEmpty } from "@/lib/search-params";

import { facetStatus } from "./-facet-status";

const NONE: readonly string[] = [];

/** `atlas/web` of `https://github.com/atlas/web`. */
const pathOf = (url: string) => new URL(url).pathname.slice(1);

/** The GitHub repositories whose work the page shows. The list loads as it opens, or to name the chosen ones. */
export function WorkRepositoryFilter({
	workspaceSlug,
	selected = NONE,
	onChange,
}: {
	workspaceSlug: string;
	selected?: readonly string[];
	onChange: (repository: WorkSearch["repository"]) => void;
}) {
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
			status={facetStatus(repositories, "repositories")}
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
