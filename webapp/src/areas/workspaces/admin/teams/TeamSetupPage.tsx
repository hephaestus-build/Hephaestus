import { Users } from "lucide-react";
import { ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { isAvailableReference } from "@/lib/item-reference";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { LabelInfo, TeamInfo, RepositoryInfo } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SearchInput } from "@/components/ui/input-group";
import { Skeleton } from "@/components/ui/skeleton";
import { refKey } from "@/integrations/items/ladder";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { byLabel } from "./repository-labels";
import { TeamTree, type TeamChangesPending } from "./TeamTree";

export interface TeamSetupPageProps {
	teams: TeamInfo[];
	state: RetainedReadState;
	search: string;
	onSearchChange: (search: string) => void;
	pending?: TeamChangesPending;
	onHideTeam: (teamId: number, hidden: boolean) => Promise<void>;
	onToggleRepositoryVisibility: (
		teamId: number,
		repositoryId: number,
		hidden: boolean,
	) => Promise<void>;
	onAddLabelToTeam?: (teamId: number, labelId: number) => Promise<void>;
	onRemoveLabelFromTeam?: (teamId: number, labelId: number) => Promise<void>;
}

/**
 * The ids the tree still shows: a team whose own name matches, plus every ancestor down to it, so a
 * deep match stays reachable inside its branch. An empty search shows everything.
 */
function teamsMatchingSearch(
	search: string,
	teams: TeamInfo[],
	roots: TeamInfo[],
	childrenMap: Map<number, TeamInfo[]>,
): Set<number> {
	const normalizedSearch = search.trim().toLowerCase();
	if (!normalizedSearch) {
		return new Set(teams.map((t) => t.id));
	}

	const result = new Set<number>();
	const memo = new Map<number, boolean>();
	const hasMatchInSubtree = (team: TeamInfo): boolean => {
		const cached = memo.get(team.id);
		if (cached !== undefined) {
			return cached;
		}
		if (refText(team.reference, "placed").toLowerCase().includes(normalizedSearch)) {
			memo.set(team.id, true);
			return true;
		}
		for (const child of childrenMap.get(team.id) ?? []) {
			if (hasMatchInSubtree(child)) {
				memo.set(team.id, true);
				return true;
			}
		}
		memo.set(team.id, false);
		return false;
	};

	const traverse = (node: TeamInfo) => {
		if (!hasMatchInSubtree(node)) {
			return;
		}
		result.add(node.id);
		for (const child of childrenMap.get(node.id) ?? []) {
			traverse(child);
		}
	};
	for (const root of roots) {
		traverse(root);
	}
	return result;
}

/** Workspace admins choose which teams and repositories count toward workspace activity. */
export function TeamSetupPage({
	teams,
	state,
	search,
	onSearchChange,
	pending,
	onHideTeam,
	onToggleRepositoryVisibility,
	onAddLabelToTeam,
	onRemoveLabelFromTeam,
}: TeamSetupPageProps) {
	const allTeamsById = new Map(teams.map((t) => [t.id, t]));

	const childrenMap = new Map<number, TeamInfo[]>();
	for (const t of teams) {
		const pid = t.parentId;
		if (pid !== undefined && allTeamsById.has(pid)) {
			const siblings = childrenMap.get(pid) ?? [];
			siblings.push(t);
			childrenMap.set(pid, siblings);
		}
	}
	for (const siblings of childrenMap.values()) {
		siblings.sort((a, b) =>
			refText(a.reference, "named").localeCompare(refText(b.reference, "named")),
		);
	}

	// A team whose parent is missing from the page is a root here rather than an orphan nobody renders.
	const rootsAll = teams
		.filter((t) => t.parentId === undefined || !allTeamsById.has(t.parentId))
		.sort((a, b) => refText(a.reference, "named").localeCompare(refText(b.reference, "named")));

	const displaySet = teamsMatchingSearch(search, teams, rootsAll, childrenMap);
	const roots = rootsAll.filter((team) => displaySet.has(team.id));

	const repoLabelCatalog = new Map<string, Map<number, LabelInfo>>();
	for (const t of teams) {
		if (!isAvailableReference(t.reference)) {
			continue;
		}
		for (const repo of t.repositories) {
			if (!isAvailableReference(repo.reference)) {
				continue;
			}
			const key = refKey(repo.reference);
			const byId = repoLabelCatalog.get(key) ?? new Map<number, LabelInfo>();
			for (const lbl of repo.labels ?? []) {
				byId.set(lbl.id, lbl);
			}
			repoLabelCatalog.set(key, byId);
		}
	}

	const getCatalogLabels = (repo: RepositoryInfo): LabelInfo[] => {
		const byId = isAvailableReference(repo.reference)
			? repoLabelCatalog.get(refKey(repo.reference))
			: undefined;
		if (!byId) {
			return [];
		}
		return [...byId.values()].sort(byLabel);
	};

	const header = (
		<PageHeader
			title={PAGE_LABELS["team-setup"]}
			description="Choose which teams, groups, repositories and projects count in workspace activity. Use labels to limit which issues and code changes count."
		/>
	);

	if (state.status === "error") {
		return (
			<PageLayout>
				{header}
				<QueryErrorAlert title="We could not load teams" {...state} />
			</PageLayout>
		);
	}

	if (state.status === "loading") {
		return (
			<PageLayout>
				{header}
				<div className="flex items-center justify-between">
					<Skeleton className="h-10 w-64" />
					<Skeleton className="h-10 w-32" />
				</div>
				<div className="space-y-4">
					{["a", "b", "c", "d"].map((id) => (
						<Skeleton key={`loading-${id}`} className="h-32" />
					))}
				</div>
			</PageLayout>
		);
	}

	return (
		<PageLayout>
			{header}
			{state.refreshFailure !== undefined && (
				<QueryErrorAlert title="We could not refresh teams" {...state.refreshFailure} />
			)}
			<SearchInput
				className="w-full sm:max-w-md"
				aria-label="Search teams"
				placeholder="Search teams…"
				value={search}
				onChange={(event) => onSearchChange(event.target.value)}
			/>
			{roots.length === 0 ? (
				<EmptyState
					headingLevel={2}
					icon={<Users />}
					title="No teams found"
					description={
						teams.length === 0 ? "This workspace has no teams." : "Try a different search."
					}
				/>
			) : (
				<ItemScope
					items={teams.flatMap((team) => [
						team.reference,
						...team.repositories.map((repo) => repo.reference),
					])}
				>
					<div className="space-y-4">
						{roots.map((team) => (
							<TeamTree
								key={team.id}
								team={team}
								childrenMap={childrenMap}
								displaySet={displaySet}
								pending={pending}
								onToggleVisibility={async (teamId, hidden) => onHideTeam(teamId, hidden)}
								onToggleRepositoryVisibility={onToggleRepositoryVisibility}
								onAddLabel={onAddLabelToTeam}
								onRemoveLabel={onRemoveLabelFromTeam}
								getCatalogLabels={getCatalogLabels}
							/>
						))}
					</div>
				</ItemScope>
			)}
		</PageLayout>
	);
}
