import { Plus, RotateCcw, Shapes } from "lucide-react";
import { type ReactNode, useState } from "react";

import { cn } from "cn";
import type { CatalogGroup, CatalogPractice } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { ConfirmDialogContent, ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Button, buttonVariants } from "@/components/ui/button";
import { catalogChangeCounts } from "./catalog-entry-state";
import { filterCatalog } from "./catalog-filter";
import { type CatalogSearch, catalogPracticeLevel } from "./catalog-search";
import { CatalogFilters } from "./CatalogFilters";
import { CatalogSummary } from "./CatalogSummary";
import { CatalogTree } from "./CatalogTree";

export interface CatalogPageProps {
	groups: readonly CatalogGroup[];
	practices: readonly CatalogPractice[];
	search: CatalogSearch;
	writePending?: boolean;
	pendingPracticeSlugs?: ReadonlySet<string>;
	pendingGroupSlugs?: ReadonlySet<string>;
	onSearchChange: (search: CatalogSearch) => void;
	onPracticeStatusChange: (practice: CatalogPractice, offered: boolean) => void;
	onGroupStatusChange: (group: CatalogGroup, offered: boolean) => void;
	onReorderGroups: (orderedSlugs: string[]) => void;
	onPlacePractice: (practiceSlug: string, groupSlug: string | null, position: number) => void;
	onResetOrder: () => void;
}

const NO_SLUGS: ReadonlySet<string> = new Set();

export function CatalogPage({
	groups,
	practices,
	search,
	writePending = false,
	pendingPracticeSlugs = NO_SLUGS,
	pendingGroupSlugs = NO_SLUGS,
	onSearchChange,
	onPracticeStatusChange,
	onGroupStatusChange,
	onReorderGroups,
	onPlacePractice,
	onResetOrder,
}: CatalogPageProps) {
	const [excludingGroup, setExcludingGroup] = useState<CatalogGroup | null>(null);
	const [resettingOrder, setResettingOrder] = useState(false);
	const { visiblePractices, visibleGroups, canReorder } = filterCatalog(groups, practices, search);
	const visiblePracticeSlugs = new Set(visiblePractices.map((practice) => practice.slug));
	const visibleGroupSlugs = new Set(visibleGroups.map((group) => group.slug));
	const forcedOpenGroups = canReorder ? undefined : visibleGroupSlugs;
	const catalogIsEmpty = groups.length === 0 && practices.length === 0;
	const nothingMatches = visibleGroups.length === 0 && visiblePractices.length === 0;
	const exclusion = excludingGroup && {
		group: excludingGroup,
		affected: practices.filter(
			(practice) => practice.groupSlug === excludingGroup.slug && practice.offered,
		),
	};

	let catalog: ReactNode;
	if (catalogIsEmpty) {
		catalog = (
			<EmptyState
				className="min-h-56"
				icon={<Shapes aria-hidden />}
				title="The catalog is empty"
				description="Create a group or practice, then include it for workspace admins."
				action={
					<DetailStackLink entry={catalogPracticeLevel()} className={cn(buttonVariants())}>
						<Plus className="mr-1.5 size-4" aria-hidden />
						Create practice
					</DetailStackLink>
				}
			/>
		);
	} else if (nothingMatches) {
		catalog = (
			<EmptyState
				className="min-h-56"
				icon={<Shapes aria-hidden />}
				title="Nothing matches"
				description="Adjust the search or filters to see more of the catalog."
				action={
					<Button variant="outline" onClick={() => onSearchChange({})}>
						Clear search and filters
					</Button>
				}
			/>
		);
	} else {
		catalog = (
			<CatalogTree
				groups={groups}
				practices={practices}
				visibleGroupSlugs={visibleGroupSlugs}
				visiblePracticeSlugs={visiblePracticeSlugs}
				forceOpenGroupSlugs={forcedOpenGroups}
				canReorder={canReorder}
				writePending={writePending}
				pendingGroupSlugs={pendingGroupSlugs}
				pendingPracticeSlugs={pendingPracticeSlugs}
				onGroupStatusChange={onGroupStatusChange}
				onPracticeStatusChange={onPracticeStatusChange}
				onExcludeGroup={setExcludingGroup}
				onReorderGroups={onReorderGroups}
				onPlacePractice={onPlacePractice}
			/>
		);
	}

	return (
		<>
			<div className="space-y-4">
				<CatalogSummary
					counts={catalogChangeCounts({ groups, practices })}
					reviewing={search.review}
					onReviewChanges={() => onSearchChange({ review: true })}
				/>
				<CatalogFilters search={search} practices={practices} onSearchChange={onSearchChange} />
				{!catalogIsEmpty && (
					<div className="flex flex-wrap items-center justify-between gap-3 text-sm">
						<p className="text-muted-foreground">
							{canReorder
								? "Drag groups and practices to change the order new workspaces see."
								: "Clear the search and filters to reorder the catalog."}
						</p>
						<Button
							variant="outline"
							size="sm"
							disabled={writePending}
							onClick={() => setResettingOrder(true)}
						>
							<RotateCcw className="mr-1.5 size-4" aria-hidden />
							Use Hephaestus order
						</Button>
					</div>
				)}

				{catalog}
			</div>

			<AlertDialog open={resettingOrder} onOpenChange={setResettingOrder}>
				<ConfirmDialogContent
					title="Use the Hephaestus order?"
					description="Groups and practices will return to the order included with this Hephaestus version. Definitions and inclusion will not change."
					confirmVariant="default"
					confirmLabel="Use Hephaestus order"
					onConfirm={onResetOrder}
				/>
			</AlertDialog>

			<ConfirmDialog
				subject={exclusion}
				onClose={() => setExcludingGroup(null)}
				title={({ group }) => `Exclude group “${group.name}”?`}
				description={({ affected }) =>
					affected.length === 0
						? "Workspace admins will no longer be able to add this group. No additional practices are affected. Existing workspace copies will not change."
						: `Workspace admins will no longer be able to add this group. This also excludes ${affected.length} included ${
								affected.length === 1 ? "practice" : "practices"
							}. Existing workspace copies will not change.`
				}
				details={({ affected }) =>
					affected.length > 0 && (
						<ul
							aria-label="Practices this also excludes"
							className="max-h-40 list-disc overflow-y-auto pl-5 text-sm text-muted-foreground"
						>
							{affected.map((practice) => (
								<li key={practice.slug}>{practice.definition.name}</li>
							))}
						</ul>
					)
				}
				confirmVariant="default"
				confirmLabel="Exclude group"
				onConfirm={({ group }) => onGroupStatusChange(group, false)}
			/>
		</>
	);
}
