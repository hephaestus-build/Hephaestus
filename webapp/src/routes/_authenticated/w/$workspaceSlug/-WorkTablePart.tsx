import { getRouteApi, Link } from "@tanstack/react-router";

import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { workTypeOfKind } from "@/domain/integrations/registry";
import { itemLevel, listLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { useNow } from "@/lib/hooks/use-now";
import { useSearchState } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import { useWorkspaceTools, workTypeOf } from "@/modules/context/connections/workspace-tools";
import { periodFromSearch } from "@/modules/context/queries/activity/activity-period";
import type { WorkGroup } from "@/modules/context/queries/activity/activity-search";
import { CopyWorkAction } from "@/modules/context/queries/work/CopyWorkAction";
import { useWorkCopy } from "@/modules/context/queries/work/use-work-copy";
import { useWorkTable } from "@/modules/context/queries/work/use-work-table";
import { listedStatuses, workFilterChoices } from "@/modules/context/queries/work/work-filters";
import { groupLink, groupOf, groupsOf } from "@/modules/context/queries/work/work-pages";
import { tableQuestion } from "@/modules/context/queries/work/work-question";
import { WorkTable } from "@/modules/context/queries/work/WorkTable";
import { WorkTableFilters } from "@/modules/context/queries/work/WorkTableFilters";

import { useImportingTools } from "./-use-importing-tools";
import { useWorkConnections } from "./-use-work-connections";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const GROUP_LABELS = {
	type: "Type",
	status: "Status",
	week: "Week",
	person: "Person",
} satisfies Record<WorkGroup, string>;

/**
 * The table under the charts: the work of the page in the groups that its address names.
 * `listFailed` says that its read failed with nothing to show. The table then says so, and the
 * page mounts no part over it: the page has one alert for one failure. When the table reads
 * again, the parts mount, and a read of them that failed starts again.
 */
export function useWorkTablePart(workspaceSlug: string) {
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const today = new Date(useNow());
	const { workspaces } = useActiveWorkspaceSlug();
	const importing = useImportingTools();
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
		personLink: (personId) => (
			<Link to="/w/$workspaceSlug/people/$personId" params={{ workspaceSlug, personId }} />
		),
		statusName: (type, status) => statusesOf(type).find(({ code }) => code === status)?.label,
	});
	const types = (search.type ?? []).flatMap((key) => workTypeOfKind(key)?.label ?? []);
	const choices = workFilterChoices(tools, search);
	const statuses = choices.statuses.filter(({ value }) => search.status?.includes(value) === true);
	// On the work of everyone, a role is that of the chosen person.
	const hasPerson = own || search.person !== undefined;
	const role = hasPerson ? choices.roles.find(({ value }) => value === search.role) : undefined;
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const copy = useWorkCopy({
		workspaceSlug,
		question,
		title: [
			types.join(", ") || (question?.filters.of === "activity" ? "Activity" : "Work"),
			statuses.map(({ label }) => label).join(", "),
			role?.label,
			own ? undefined : workspace?.displayName,
		]
			.filter(hasText)
			.join(" · "),
		people: !own,
	});
	return {
		listFailed: state?.status === "error",
		list: state && (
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
				importing={importing}
				filters={
					<WorkTableFilters
						tools={tools}
						search={search}
						hasPerson={hasPerson}
						onChange={(patch) => {
							void setSearch((previous) => ({ ...previous, ...patch }), {
								state: true,
								replace: true,
							});
						}}
					/>
				}
				action={copy && <CopyWorkAction {...copy} />}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
			/>
		),
	};
}
