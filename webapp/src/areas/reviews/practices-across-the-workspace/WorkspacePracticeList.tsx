import { ClipboardCheckIcon } from "lucide-react";
import { type ComponentProps, type ReactElement, type ReactNode, useState } from "react";

import type { GroupRef, Standing, StandingBasis, WorkspaceSplit } from "@/api/types.gen";
import { StandingBasisNote } from "@/areas/reviews/vocabulary/StandingBasisNote";
import { ManagePage } from "@/components/patterns/page/ManagePage";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { GroupName } from "@/components/practice-vocabulary/GroupName";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary } from "@/components/ui/collapsible";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import type { PanelState } from "@/lib/panel-state";
import { PracticeResultHead } from "./PracticeResultCells";

import { NOBODY_YET, splitTotalText } from "./across-workspace-copy";
import { WorkspacePracticeRow } from "./WorkspacePracticeRow";
import { SplitLegend, WorkspaceSplitBar } from "./WorkspaceSplitBar";

export interface PracticeListGroup {
	group: GroupRef | null;
	rows: (ComponentProps<typeof WorkspacePracticeRow> & { id: string })[];
	split?: WorkspaceSplit;
	yourStanding?: Standing;
	yourBasis?: StandingBasis;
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
	backTo?: ReactElement;
	resultsLabel?: string;
	actions?: ReactElement;
	editing?: ReactNode;
	comparison?: ReactNode;
	standingError?: ReactNode;
	groupDetails?: (group: GroupRef) => ReactNode;
}

export function WorkspacePracticeList({
	state,
	search,
	onSearch,
	hasFilters,
	onReset,
	backTo,
	resultsLabel,
	filters,
	actions,
	editing,
	comparison,
	standingError,
	groupDetails,
}: WorkspacePracticeListProps) {
	const groups = state.status === "ready" ? state.groups : [];
	const hasBars = groups.some(
		({ split, rows }) =>
			(split?.people ?? 0) >= 5 || rows.some(({ split: ownSplit }) => (ownSplit?.people ?? 0) >= 5),
	);
	const managing = backTo !== undefined;
	const body = (
		<>
			{comparison}
			{standingError}
			<FilterToolbar hasFilter={hasFilters} onReset={onReset}>
				<Input
					type="search"
					className="sm:w-64"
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
					title="Couldn’t load practices"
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
			{groups.length > 0 && (
				<Table aria-label="Practices" bordered>
					<TableHeader>
						<TableRow>
							<TableHead scope="col" className="sticky left-0 z-1 bg-card">
								Practice
							</TableHead>
							{managing ? (
								<>
									<TableHead scope="col">Sending</TableHead>
									<TableHead scope="col">Version</TableHead>
								</>
							) : (
								<>
									<TableHead scope="col" className="min-w-40">
										Standing
									</TableHead>
									{resultsLabel !== undefined && <PracticeResultHead label={resultsLabel} />}
								</>
							)}
							<TableHead scope="col">
								<span className="sr-only">Actions</span>
							</TableHead>
						</TableRow>
					</TableHeader>
					{groups.map((entry) => (
						<GroupRows
							key={entry.group?.slug ?? ""}
							entry={entry}
							groupDetails={groupDetails}
							hasFilters={hasFilters}
							managing={managing}
							results={resultsLabel !== undefined}
						/>
					))}
				</Table>
			)}
		</>
	);
	return backTo ? (
		<ManagePage
			title="Manage practices"
			backTo={{ name: "Practices", render: backTo }}
			actions={actions}
		>
			{body}
		</ManagePage>
	) : (
		<PageLayout>
			<PageHeader title="Practices" actions={actions} />
			{body}
		</PageLayout>
	);
}

function GroupRows({
	entry,
	groupDetails,
	hasFilters,
	managing,
	results,
}: Pick<WorkspacePracticeListProps, "groupDetails" | "hasFilters"> & {
	entry: PracticeListGroup;
	managing: boolean;
	results: boolean;
}) {
	const { group, rows, split, yourStanding, yourBasis, hidden, actions } = entry;
	const [collapsed, setCollapsed] = useState(false);
	const name = group?.name ?? "Ungrouped";
	const visual = group ? getGroupVisual(group.icon, group.color) : undefined;
	const heading = visual ? <GroupName name={name} icon={visual.Icon} pill={visual.pill} /> : name;
	return (
		<TableBody aria-label={name}>
			<TableRow variant="highlighted">
				<TableHead
					scope="rowgroup"
					className="sticky left-0 z-1 bg-card py-2 whitespace-normal max-sm:max-w-36"
				>
					{rows.length === 0 ? (
						heading
					) : (
						<Collapsible open={!collapsed} onOpenChange={(open) => setCollapsed(!open)}>
							<CollapsibleSummary>
								{heading}
								<span className="text-muted-foreground tabular-nums">{rows.length}</span>
							</CollapsibleSummary>
						</Collapsible>
					)}
					{hidden === true && (
						<span className="text-xs text-muted-foreground">Hidden from members</span>
					)}
					{!managing && yourBasis && <StandingBasisNote basis={yourBasis} />}
				</TableHead>
				{!managing && (
					<TableCell>
						{split &&
							(split.people === null || split.people === 0 ? (
								<span className="text-xs text-muted-foreground">
									{split.people === null ? splitTotalText(split) : NOBODY_YET}
								</span>
							) : (
								<WorkspaceSplitBar split={split} yourStanding={yourStanding} quiet />
							))}
						{hasFilters && split && <p className="text-xs text-muted-foreground">Whole group</p>}
					</TableCell>
				)}
				<TableCell colSpan={managing ? 3 : 1 + Number(results) * 6}>
					<div className="flex items-center justify-end gap-2">
						{group && groupDetails?.(group)}
						{actions}
					</div>
				</TableCell>
			</TableRow>
			{!collapsed &&
				rows.map(({ id, ...row }) => (
					<WorkspacePracticeRow
						key={id}
						{...row}
						showResults={results}
						quietSplit
						split={split?.people === null && row.split?.people === null ? undefined : row.split}
					/>
				))}
		</TableBody>
	);
}
