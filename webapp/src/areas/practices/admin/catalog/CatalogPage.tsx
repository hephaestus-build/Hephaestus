import { Plus, RotateCcw, Shapes } from "lucide-react";
import { type ReactNode, useState } from "react";

import { cn } from "cn";
import type { CatalogGroup, CatalogPractice } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { ConfirmDialogContent, ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Button, buttonVariants } from "@/components/ui/button";
import { SearchInput } from "@/components/ui/input-group";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import {
	isKnownItemKind,
	ITEM_KIND_VALUES,
	itemKindLabel,
	type KnownItemKind,
} from "@/lib/item-kinds";
import { hasText } from "@/lib/text";

import { catalogChangeCounts, needsReview } from "./catalog-entry-state";
import { type CatalogSearch, catalogPracticeLevel } from "./catalog-search";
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

type StatusFilter = "OFFERED" | "NOT_OFFERED" | "ALL";
type KindFilter = KnownItemKind | "ALL";

function kindFilters(
	practices: readonly CatalogPractice[],
	selected: KindFilter,
): { value: KindFilter; label: string }[] {
	const kinds = ITEM_KIND_VALUES.filter(
		(kind) => kind === selected || practices.some((practice) => practice.kind === kind),
	);
	return [
		{ value: "ALL", label: "All work" },
		...kinds.map((kind) => ({ value: kind, label: itemKindLabel(kind, 2) })),
	];
}

const STATUS_FILTERS = [
	{ value: "ALL", label: "All" },
	{ value: "OFFERED", label: "Included" },
	{ value: "NOT_OFFERED", label: "Excluded" },
] satisfies { value: StatusFilter; label: string }[];

function matches(haystack: (string | null | undefined)[], needle: string): boolean {
	return !needle || haystack.some((value) => value?.toLowerCase().includes(needle) === true);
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
	const query = search.q ?? "";
	const status: StatusFilter = search.status ?? "ALL";
	const kind: KindFilter = search.kind ?? "ALL";
	const reviewOnly = search.review === true;
	const needle = query.trim().toLowerCase();
	const groupBySlug = new Map(groups.map((group) => [group.slug, group]));
	const matchesStatus = (offered: boolean) =>
		status === "ALL" || (status === "OFFERED") === offered;

	const visiblePractices = practices.filter(
		(practice) =>
			(!reviewOnly || needsReview(practice)) &&
			matchesStatus(practice.offered) &&
			(kind === "ALL" || practice.kind === kind) &&
			matches(
				[
					practice.definition.name,
					practice.slug,
					practice.groupSlug,
					hasText(practice.groupSlug) ? groupBySlug.get(practice.groupSlug)?.name : undefined,
				],
				needle,
			),
	);
	const visiblePracticeSlugs = new Set(visiblePractices.map((practice) => practice.slug));
	const groupsHoldingMatches = new Set(
		visiblePractices
			.map((practice) => practice.groupSlug)
			.filter((slug): slug is string => hasText(slug)),
	);
	const visibleGroups = groups.filter(
		(group) =>
			groupsHoldingMatches.has(group.slug) ||
			(kind === "ALL" &&
				(!reviewOnly || needsReview(group)) &&
				matchesStatus(group.offered) &&
				matches([group.name, group.slug, group.description], needle)),
	);

	const visibleGroupSlugs = new Set(visibleGroups.map((group) => group.slug));
	const canReorder = !needle && status === "ALL" && kind === "ALL" && !reviewOnly;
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
					reviewing={reviewOnly}
					onReviewChanges={() => onSearchChange({ review: true })}
				/>
				<CatalogFilters
					search={search}
					kinds={kindFilters(practices, kind)}
					onSearchChange={onSearchChange}
				/>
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

function CatalogFilters({
	search,
	kinds,
	onSearchChange,
}: {
	search: CatalogSearch;
	kinds: { value: KindFilter; label: string }[];
	onSearchChange: (search: CatalogSearch) => void;
}) {
	const status: StatusFilter = search.status ?? "ALL";
	const kind: KindFilter = search.kind ?? "ALL";
	return (
		<div className="grid gap-2 sm:grid-cols-2 lg:flex lg:items-center">
			{search.review && (
				<Button
					variant="secondary"
					size="sm"
					onClick={() => onSearchChange({ ...search, review: undefined })}
				>
					Show all entries
				</Button>
			)}
			<SearchInput
				className="sm:col-span-2 lg:w-64"
				value={search.q ?? ""}
				onChange={(event) => onSearchChange({ ...search, q: event.target.value || undefined })}
				placeholder="Search the catalog"
				aria-label="Search the catalog"
			/>
			<Select
				items={STATUS_FILTERS}
				value={status}
				onValueChange={requireSelection((value) =>
					onSearchChange({ ...search, status: value === "ALL" ? undefined : value }),
				)}
			>
				<SelectTrigger className="w-full lg:hidden" aria-label="Filter by inclusion in workspaces">
					<SelectValue />
				</SelectTrigger>
				<SelectContent aria-label="Filter by inclusion in workspaces" />
			</Select>
			<SegmentedControl
				value={status}
				onValueChange={(value) => {
					if (value !== null) {
						onSearchChange({ ...search, status: value === "ALL" ? undefined : value });
					}
				}}
				aria-label="Filter by inclusion in workspaces"
				className="hidden lg:inline-flex"
			>
				{STATUS_FILTERS.map((filter) => (
					<SegmentedControlItem key={filter.value} value={filter.value}>
						{filter.label}
					</SegmentedControlItem>
				))}
			</SegmentedControl>
			<Select
				items={kinds}
				value={kind}
				onValueChange={requireSelection((value) =>
					onSearchChange({
						...search,
						kind: isKnownItemKind(value) ? value : undefined,
					}),
				)}
			>
				<SelectTrigger className="w-full lg:w-52" aria-label="Filter by kind of work">
					<SelectValue />
				</SelectTrigger>
				<SelectContent aria-label="Filter by kind of work" />
			</Select>
		</div>
	);
}
