import { XIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import type { ProviderReference } from "@/api/types.gen";
import { ItemReference } from "@/domain/items/ItemReference";
import { type WorkOption, useWorkOptions } from "@/domain/items/work-options";
import { WorkTypeLabel } from "@/domain/items/WorkTypeLabel";

import type { FacetSource } from "@/areas/reviews/runs/admin/facet-source";
import { DateRangeFacet, dateRangeLabel } from "@/components/patterns/results/DateRangeFacet";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import { Button } from "@/components/ui/button";
import { ButtonGroup, ButtonGroupText } from "@/components/ui/button-group";
import { workKindFilterLabel } from "@/domain/items/item-kinds";
import { fromDateRange, toDateRange } from "@/lib/date-range-search";
import { nonEmpty } from "@/lib/search-params";

import { AppliedFacetPills, facetPills } from "@/components/patterns/results/AppliedFacetPills";
import { GlobalScopeRow } from "./GlobalScopeRow";
import type { PracticeFacetOption } from "./practice-facet";
import {
	type ReviewScope,
	type ReviewTab,
	SCOPE_APPLIES,
	type ScopeFacet,
	setScopeFacets,
	type TimeOrder,
} from "./review-scope";
import { type ReviewSortItem, ReviewSortSelect } from "./ReviewSortSelect";
import { ShowArchivedSwitch } from "./ShowArchivedSwitch";

export interface ScopeFiltersProps {
	/** The tab the toolbar sits on. It decides which parts of the scope narrow the list. */
	tab: ReviewTab;
	scope: ReviewScope;
	onChange: (patch: Partial<ReviewScope>) => void;
	dateTitle: string;
	/** Every practice, also those that the workspace archived. */
	practices: FacetSource<PracticeFacetOption>;
	/**
	 * The one review or item the scope is filtered to, by name — set by a "See
	 * all" link or a link from before. A record tracked from the menu of a row is the selection bar's instead,
	 * so it is left out here.
	 */
	record?: ScopeRecordFilter;
}

export interface ReviewScopeFiltersProps extends ScopeFiltersProps {
	/** Clears every part of the scope, applied or not. */
	onClear: () => void;
}

/** A filter to one record, as its pill names it. */
export interface ScopeRecordFilter {
	facet: "review" | "item";
	/** Its name, once read; until then the kind of record stands in. */
	name: string | undefined;
	reference?: ProviderReference;
	time?: string;
}

const RECORD_TITLES: Record<ScopeRecordFilter["facet"], string> = {
	review: "Review",
	item: "Work",
};

const RECORD_UNNAMED: Record<ScopeRecordFilter["facet"], string> = {
	review: "one review",
	item: "one piece of work",
};

const TIME_ORDER_ITEMS: readonly [ReviewSortItem<TimeOrder>, ...ReviewSortItem<TimeOrder>[]] = [
	{ value: "NEWEST", label: "Newest first" },
	{ value: "OLDEST", label: "Oldest first" },
];

interface ScopePill {
	key: string;
	facet: ScopeFacet;
	title: string;
	value: string;
	content?: ReactNode;
	onClear: () => void;
}

/** The shared time order, after the date it orders by. */
function ScopeOrderSelect({ scope, onChange }: Pick<ScopeFiltersProps, "scope" | "onChange">) {
	return (
		<ReviewSortSelect
			items={TIME_ORDER_ITEMS}
			value={scope.order}
			onChange={(next) => onChange({ order: next })}
		/>
	);
}

/**
 * The scope's own controls, in the order every tab shows them: practice, date, the time order, and the switch for the archived practices.
 * A part this tab cannot apply has no control; `ScopePills` keeps it visible as a muted pill. The
 * practice facet leaves out the archived practices, until the reader asks for them.
 */
function ScopeFacetControls({ tab, scope, onChange, dateTitle, practices }: ScopeFiltersProps) {
	const applies = SCOPE_APPLIES[tab];
	const [showArchived, setShowArchived] = useState(false);
	const chosen = scope.practiceSlug ?? [];
	// A chosen practice stays offered, so an archived choice can still be seen and cleared.
	const practiceOptions = showArchived
		? practices.options
		: practices.options.filter(
				(option) => option.archived !== true || chosen.includes(option.value),
			);
	return (
		<>
			{applies.includes("practice") && (
				<FacetMultiSelect
					title="Practice"
					options={practiceOptions}
					selected={chosen}
					onChange={(values) => onChange({ practiceSlug: nonEmpty(values) })}
					disabled={practices.status === "pending"}
					emptyLabel={
						practices.status === "error" ? "We could not load practices" : "No practices available"
					}
				/>
			)}
			{applies.includes("dates") && (
				<DateRangeFacet
					title={dateTitle}
					value={toDateRange(scope)}
					onChange={(range) => onChange(fromDateRange(range))}
				/>
			)}
			<ScopeOrderSelect scope={scope} onChange={onChange} />
			{/* Last and always there, so the practices move no other control when they arrive. */}
			{applies.includes("practice") && (
				<ShowArchivedSwitch
					checked={showArchived}
					onCheckedChange={setShowArchived}
					hidden={practices.options.length - practiceOptions.length}
				/>
			)}
		</>
	);
}

/**
 * The values of the practice facet as pills, for below `sm`, where the facet folds its values into a
 * count.
 */
function scopeFacetPills({
	tab,
	scope,
	onChange,
	practices,
}: Pick<ScopeFiltersProps, "tab" | "scope" | "onChange" | "practices">) {
	const applies = SCOPE_APPLIES[tab];
	return applies.includes("practice")
		? facetPills("Practice", practices.options, scope.practiceSlug, (values) =>
				onChange({ practiceSlug: nonEmpty(values) }),
			)
		: [];
}

/**
 * The scope's pills that no control shows: the one record the scope is filtered to, and every part
 * this tab cannot apply, muted, so it is never dropped without a word.
 */
function ScopePills({ tab, scope, onChange, practices, record }: ScopeFiltersProps) {
	const applies = SCOPE_APPLIES[tab];
	const pills = scopePills(scope, practices, onChange);
	const recordPill: ScopePill | undefined = record && {
		key: "record",
		facet: record.facet,
		title: RECORD_TITLES[record.facet],
		value: record.name ?? RECORD_UNNAMED[record.facet],
		content: record.reference && (
			<>
				<ItemReference
					to={record.reference}
					level={record.facet === "review" ? "short" : "placed"}
					interactive={false}
				/>
				{record.time !== undefined && <> · {record.time}</>}
			</>
		),
		onClear: () => onChange({ reviewId: undefined, itemId: undefined }),
	};
	const referencePills = [
		...referenceScopePills(scope, onChange, useWorkOptions()),
		...(recordPill ? [recordPill] : []),
	];
	const notApplied = [...pills, ...referencePills].filter((pill) => !applies.includes(pill.facet));
	return (
		<>
			{referencePills
				.filter((pill) => applies.includes(pill.facet))
				.map((pill) => (
					<ReferenceFilterPill
						key={pill.key}
						label={pill.title}
						value={pill.value}
						content={pill.content}
						onClear={pill.onClear}
					/>
				))}
			{notApplied.map((pill) => (
				<NotAppliedScopePill key={pill.key} pill={pill} />
			))}
		</>
	);
}

/**
 * The narrowing that the lists share, below the tabs (`GlobalScopeRow`): the scope's facets that this
 * tab applies, "Clear scope", and the scope's pills.
 */
export function ReviewScopeFilters(props: ReviewScopeFiltersProps) {
	const { scope, onClear } = props;
	const hasScope = setScopeFacets(scope).length > 0;
	const reordered = scope.order === "OLDEST";
	return (
		<GlobalScopeRow
			controls={<ScopeFacetControls {...props} />}
			onClear={hasScope || reordered ? onClear : undefined}
			pills={
				<>
					<AppliedFacetPills pills={scopeFacetPills(props)} />
					<ScopePills {...props} />
				</>
			}
		/>
	);
}

function scopePills(
	scope: ReviewScope,
	practices: FacetSource,
	onChange: (patch: Partial<ReviewScope>) => void,
): ScopePill[] {
	const pills: ScopePill[] = [];
	for (const pill of facetPills("Practice", practices.options, scope.practiceSlug, (values) =>
		onChange({ practiceSlug: nonEmpty(values) }),
	)) {
		pills.push({ ...pill, facet: "practice", value: pill.label });
	}
	const range = toDateRange(scope);
	const rangeText = range === undefined ? undefined : dateRangeLabel(range);
	if (rangeText !== undefined) {
		pills.push({
			key: "dates",
			facet: "dates",
			title: "Dates",
			value: rangeText,
			onClear: () => onChange({ from: undefined, to: undefined }),
		});
	}
	return pills;
}

function referenceScopePills(
	scope: ReviewScope,
	onChange: (patch: Partial<ReviewScope>) => void,
	options: readonly WorkOption[],
): ScopePill[] {
	const pills: ScopePill[] = [];
	if (scope.itemKind !== undefined) {
		const value = workKindFilterLabel(scope.itemKind, options);
		pills.push({
			key: "kind",
			facet: "kind",
			title: "Kind",
			value,
			content: <WorkTypeLabel itemKind={scope.itemKind} label={value} />,
			onClear: () => onChange({ itemKind: undefined }),
		});
	}
	return pills;
}

/** A part of the scope that this list cannot filter by, kept for the next tab. */
function NotAppliedScopePill({ pill: { title, value, content, onClear } }: { pill: ScopePill }) {
	const shown = `${title}: ${value}`;
	return (
		<ButtonGroup aria-label={shown}>
			<ButtonGroupText className="min-w-0 flex-col items-start justify-center gap-0 text-muted-foreground sm:max-w-sm sm:flex-row sm:items-center sm:gap-2">
				<span className="max-w-full truncate" title={shown}>
					{title}: {content ?? value}
				</span>
				<span className="shrink-0 text-xs">Not applied on this list</span>
			</ButtonGroupText>
			<Button
				variant="outline"
				size="icon"
				className="h-auto min-h-9 shrink-0!"
				aria-label={`Clear ${title.toLowerCase()} from the scope (${value})`}
				onClick={onClear}
			>
				<XIcon aria-hidden />
			</Button>
		</ButtonGroup>
	);
}
