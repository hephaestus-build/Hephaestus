import { getRouteApi, Link } from "@tanstack/react-router";

import { periodFromSearch } from "@/areas/work/activity/activity-period";
import type { WorkGroup } from "@/areas/work/activity/activity-search";
import { CopyWorkAction } from "@/areas/work/CopyWorkAction";
import { useWorkCopy } from "@/areas/work/hooks/use-work-copy";
import { useWorkTable } from "@/areas/work/hooks/use-work-table";
import { toolKey } from "@/areas/work/work-address";
import { listedStatuses } from "@/areas/work/work-filters";
import { groupLink, groupOf, groupsOf } from "@/areas/work/work-pages";
import { tableQuestion } from "@/areas/work/work-question";
import { WorkTable } from "@/areas/work/WorkTable";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { itemLevel, listLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { workTypeOfKey } from "@/integrations/registry";
import { hasText } from "@/lib/text";
import { useWorkspaceTools, workTypeOf } from "@/lib/workspace-tools";

import { useWorkConnections } from "./-use-work-connections";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const GROUP_LABELS = {
	type: "Type",
	status: "Status",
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
		connections === undefined
			? undefined
			: tableQuestion(search, { period: periodFromSearch(search), today });
	const { tools } = useWorkspaceTools();
	const statusesOf = (key: string) => {
		const found = workTypeOf(tools, key);
		return found ? listedStatuses(found.type) : [];
	};
	const state = useWorkTable({
		workspaceSlug,
		question,
		connections: connections ?? [],
		by,
		listLink: (query) => <WorkLevelLink level={listLevel(query)} />,
		statusName: (type, status) => statusesOf(type).find(({ code }) => code === status)?.label,
	});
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
				options={groupsOf(search)
					// A thread has no status, so its type offers no such group.
					.filter(
						(group) =>
							group !== "status" || (search.type ?? []).some((type) => statusesOf(type).length > 0),
					)
					.map((group) => ({
						key: group,
						label: GROUP_LABELS[group],
						link: <Link {...groupLink(workspaceSlug, search, group)} />,
					}))}
				state={state}
				toolName={
					chosen?.length === 1
						? tools.find(({ key }) => toolKey(key) === chosen[0])?.name
						: undefined
				}
				action={copy && <CopyWorkAction {...copy} />}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
			/>
		)
	);
}
