import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { listGitHubTeamsOptions } from "@/api/@tanstack/react-query.gen";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { nonEmpty } from "@/lib/search-params";
import { withoutHidden } from "@/modules/context/queries/work/hidden-places";

import { facetStatus, type ToolFilterProps } from "@/modules/context/queries/work/tool-filter";

const NONE: readonly string[] = [];

/** The GitHub teams whose work the page shows. The list loads as it opens, or to name the chosen ones. */
export function TeamFilterContainer({ workspaceSlug, selected = NONE, onChange }: ToolFilterProps) {
	const [opened, setOpened] = useState(false);
	const teams = useQuery({
		...listGitHubTeamsOptions({ path: { workspaceSlug } }),
		enabled: opened || selected.length > 0,
	});
	const shown = withoutHidden(teams.data ?? [], ({ parentTeamId }) => parentTeamId);
	return (
		<FacetMultiSelect
			title="Team"
			size="sm"
			options={shown.map(({ id, name, parentTeamId }) => ({
				value: id,
				label: name,
				description: shown.find((team) => team.id === parentTeamId)?.name,
			}))}
			selected={selected}
			onChange={(next) => onChange(nonEmpty(next))}
			status={facetStatus(teams.status, "teams")}
			onOpen={() => {
				setOpened(true);
				if (teams.isError) {
					void teams.refetch();
				}
			}}
			emptyLabel="No teams yet"
			unknownLabel={teams.isPending ? "Loading…" : "Unknown team"}
		/>
	);
}
