import type { CatalogPractice } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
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

import type { CatalogSearch } from "./catalog-search";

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

export function CatalogFilters({
	search,
	practices,
	onSearchChange,
}: {
	search: CatalogSearch;
	practices: readonly CatalogPractice[];
	onSearchChange: (search: CatalogSearch) => void;
}) {
	const status: StatusFilter = search.status ?? "ALL";
	const kind: KindFilter = search.kind ?? "ALL";
	const kinds = kindFilters(practices, kind);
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
			{(kind !== "ALL" || kinds.length > 2) && (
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
			)}
		</div>
	);
}
