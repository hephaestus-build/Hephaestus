import { ClipboardCheckIcon } from "lucide-react";
import type { ComponentProps, ReactElement, ReactNode } from "react";

import type { GroupRef, Standing, StandingBasis, WorkspaceSplit } from "@/api/types.gen";
import { StandingBasisNote } from "@/areas/reviews/vocabulary/StandingBasisNote";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { GroupName } from "@/components/practice-vocabulary/GroupName";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Input } from "@/components/ui/input";
import { ItemGroup } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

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
	const allExpanded = groups.reduce((count, group) => count + group.rows.length, 0) <= 8;
	return (
		<PageLayout className="gap-4">
			<PageHeader title="Practices" actions={actions} />
			{comparison}
			{standingError}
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
			{groups.map(
				({ group, rows, split, yourStanding, yourBasis, hidden, actions: groupActions }, index) => {
					const name = group?.name ?? "Ungrouped";
					const visual = group ? getGroupVisual(group.icon, group.color) : undefined;
					const heading = visual ? (
						<GroupName name={name} icon={visual.Icon} pill={visual.pill} />
					) : (
						name
					);
					return (
						<Collapsible
							key={`${group?.slug ?? ""}:${String(hasFilters)}`}
							defaultOpen={allExpanded || index === 0 || hasFilters || editing !== undefined}
						>
							<Section
								size="sm"
								className="space-y-2"
								title={
									rows.length > 0 ? (
										<CollapsibleSummary>
											{heading}
											<span className="text-xs text-muted-foreground tabular-nums">
												{rows.length}
											</span>
										</CollapsibleSummary>
									) : (
										heading
									)
								}
								actions={
									<div className="flex flex-wrap items-center justify-end gap-x-3 gap-y-1">
										{hidden === true && (
											<span className="text-xs text-muted-foreground">Hidden from members</span>
										)}
										{editing === undefined && split && (
											<div className="min-w-36 space-y-0.5">
												{split.people === null || split.people === 0 ? (
													<p className="text-xs text-muted-foreground">
														{split.people === null ? splitTotalText(split) : NOBODY_YET}
													</p>
												) : (
													<div className="flex items-center gap-2">
														<WorkspaceSplitBar split={split} yourStanding={yourStanding} quiet />
														<span className="shrink-0 text-xs text-muted-foreground tabular-nums">
															{splitTotalText(split)}
														</span>
													</div>
												)}
												{hasFilters && <p className="text-xs text-muted-foreground">Whole group</p>}
											</div>
										)}
										{group !== null && groupDetails?.(group)}
										{groupActions}
									</div>
								}
							>
								{editing === undefined && yourBasis && <StandingBasisNote basis={yourBasis} />}
								{rows.length > 0 && (
									<CollapsibleContent>
										<ItemGroup variant="outline" aria-label={name}>
											{rows.map(({ id, ...row }) => (
												<WorkspacePracticeRow
													key={id}
													{...row}
													quietSplit
													split={
														split?.people === null && row.split?.people === null
															? undefined
															: row.split
													}
												/>
											))}
										</ItemGroup>
									</CollapsibleContent>
								)}
							</Section>
						</Collapsible>
					);
				},
			)}
		</PageLayout>
	);
}
