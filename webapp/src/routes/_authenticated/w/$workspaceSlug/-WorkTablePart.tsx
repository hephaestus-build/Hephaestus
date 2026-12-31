import { getRouteApi, Link } from "@tanstack/react-router";

import { periodFromSearch } from "@/areas/work/activity/activity-period";
import type { WorkGroup } from "@/areas/work/activity/activity-search";
import { useWorkTable } from "@/areas/work/hooks/use-work-table";
import { groupLink, groupOf, groupsOf, queryOf } from "@/areas/work/work-pages";
import { workQuestion } from "@/areas/work/work-question";
import { WorkTable } from "@/areas/work/WorkTable";
import { useNow } from "@/hooks/use-now";
import { itemLevel, listLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";

import { useWorkConnections } from "./-use-work-connections";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const GROUP_LABELS = {
	type: "Type",
	week: "Week",
} satisfies Record<WorkGroup, string>;

/** The table under the charts: the work of the page in the groups that its address names. */
export function WorkTablePart({ workspaceSlug }: { workspaceSlug: string }) {
	const search = Route.useSearch();
	const today = new Date(useNow());
	const connections = useWorkConnections(workspaceSlug);
	const by = groupOf(search);
	const question =
		// The read takes no repository. Without a table the page never shows work that its filter leaves out.
		connections === undefined || search.repo !== undefined
			? undefined
			: workQuestion(
					// The last day of the page's period is in it, and a query names the day after. The period says it.
					{ ...queryOf(search, connections), from: undefined, to: undefined },
					{ own: search.view !== "workspace", period: periodFromSearch(search), today },
				);
	const state = useWorkTable({
		workspaceSlug,
		question,
		connections: connections ?? [],
		by,
		listLink: (query) => <WorkLevelLink level={listLevel(query)} />,
	});
	return (
		state && (
			<WorkTable
				groupBy={by}
				options={groupsOf(search).map((group) => ({
					key: group,
					label: GROUP_LABELS[group],
					link: <Link {...groupLink(workspaceSlug, search, group)} />,
				}))}
				state={state}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
			/>
		)
	);
}
