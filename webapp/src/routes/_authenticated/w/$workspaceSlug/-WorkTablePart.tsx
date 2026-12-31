import { getRouteApi, Link } from "@tanstack/react-router";

import { periodFromSearch } from "@/areas/work/activity/activity-period";
import type { WorkGroup } from "@/areas/work/activity/activity-search";
import { CopyWorkAction } from "@/areas/work/CopyWorkAction";
import { useWorkCopy } from "@/areas/work/hooks/use-work-copy";
import { useWorkTable } from "@/areas/work/hooks/use-work-table";
import { groupLink, groupOf, groupsOf, queryOf } from "@/areas/work/work-pages";
import { workQuestion } from "@/areas/work/work-question";
import { WorkTable } from "@/areas/work/WorkTable";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { itemLevel, listLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { workTypeOfKey } from "@/integrations/registry";
import { hasText } from "@/lib/text";
import { useWorkspaceTools } from "@/lib/workspace-tools";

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
	const { workspaces } = useActiveWorkspaceSlug();
	const connections = useWorkConnections(workspaceSlug);
	const own = search.view !== "workspace";
	const by = groupOf(search);
	const question =
		// The read takes no repository. Without a table the page never shows work that its filter leaves out.
		connections === undefined || search.repo !== undefined
			? undefined
			: workQuestion(
					// The last day of the page's period is in it, and a query names the day after. The period says it.
					{ ...queryOf(search, connections), from: undefined, to: undefined },
					{ own, period: periodFromSearch(search), today },
				);
	const state = useWorkTable({
		workspaceSlug,
		question,
		connections: connections ?? [],
		by,
		listLink: (query) => <WorkLevelLink level={listLevel(query)} />,
	});
	const { tools } = useWorkspaceTools();
	const chosen = question?.filters.tool;
	const types = (search.type ?? []).flatMap((key) => workTypeOfKey(key)?.label ?? []);
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const copy = useWorkCopy({
		workspaceSlug,
		question,
		title: [types.join(", ") || "Activity", own ? undefined : workspace?.displayName]
			.filter(hasText)
			.join(" · "),
		people: !own,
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
				toolName={
					chosen?.length === 1 ? tools.find(({ key }) => key === chosen[0])?.name : undefined
				}
				action={copy && <CopyWorkAction {...copy} />}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
			/>
		)
	);
}
