import { ClipboardCheckIcon } from "lucide-react";
import type { ComponentProps, ReactElement, ReactNode } from "react";

import type { GroupRef, WorkspaceSplit } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { GroupName } from "@/components/practice-vocabulary/GroupName";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { ItemGroup } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

import { WorkspacePracticeRow } from "./WorkspacePracticeRow";
import { SplitLegend, WorkspaceSplitBar } from "./WorkspaceSplitBar";

export interface PracticeListGroup {
	group: GroupRef | null;
	rows: Array<ComponentProps<typeof WorkspacePracticeRow> & { id: string }>;
	split?: WorkspaceSplit;
	hidden?: boolean;
	actions?: ReactElement;
}

interface WorkspacePracticeListProps {
	state: PanelState<{ groups: PracticeListGroup[] }>;
	search: string;
	onSearch: (search: string) => void;
	hasFilters: boolean;
	onReset: () => void;
	filters?: ReactNode;
	actions?: ReactElement;
	editing?: ReactNode;
	comparison?: ReactNode;
}

export function WorkspacePracticeList({
	state,
	search,
	onSearch,
	hasFilters,
	onReset,
	filters,
	actions,
	editing,
	comparison,
}: WorkspacePracticeListProps) {
	const groups = state.status === "ready" ? state.groups : [];
	const hasBars = groups.some(({ rows }) => rows.some(({ split }) => (split?.people ?? 0) >= 5));
	return (
		<PageLayout>
			<PageHeader title="Practices" actions={actions} />
			<FilterToolbar hasFilter={hasFilters} onReset={onReset}>
				<Input
					type="search"
					aria-label="Search practices"
					placeholder="Search practices"
					value={search}
					onChange={(event) => onSearch(event.currentTarget.value)}
				/>
				{filters}
			</FilterToolbar>
			{editing}
			{state.status === "loading" && (
				<div role="status" aria-busy="true" aria-label="Loading practices" className="space-y-2">
					<Skeleton className="h-5 w-36" />
					<Skeleton className="h-32 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load practices"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && groups.length === 0 && (
				<EmptyState
					icon={<ClipboardCheckIcon />}
					title={hasFilters ? "No matching practices" : "No practices yet"}
					action={
						hasFilters && (
							<Button variant="outline" onClick={onReset}>
								Clear filters
							</Button>
						)
					}
				/>
			)}
			{editing === undefined && hasBars && <SplitLegend scope="practice" />}
			{groups.map(({ group, rows, split, hidden, actions: groupActions }) => {
				const name = group?.name ?? "Ungrouped";
				const visual = group ? getGroupVisual(group.icon, group.color) : undefined;
				return (
					<Section
						key={group?.slug ?? ""}
						title={visual ? <GroupName name={name} icon={visual.Icon} pill={visual.pill} /> : name}
						actions={groupActions}
					>
						{hidden === true && (
							<p className="text-sm text-muted-foreground">Hidden from members</p>
						)}
						{editing === undefined && split && (
							<div className="max-w-sm space-y-1">
								{hasFilters && <p className="text-xs text-muted-foreground">Whole group</p>}
								{(split.people ?? 0) >= 5 ? (
									<WorkspaceSplitBar split={split} />
								) : (
									<p className="text-xs text-muted-foreground">Fewer than 5 people</p>
								)}
							</div>
						)}
						<ItemGroup variant="outline" aria-label={name}>
							{rows.map(({ id, ...row }) => (
								<WorkspacePracticeRow key={id} {...row} split={row.split} />
							))}
						</ItemGroup>
					</Section>
				);
			})}
			{comparison}
		</PageLayout>
	);
}
