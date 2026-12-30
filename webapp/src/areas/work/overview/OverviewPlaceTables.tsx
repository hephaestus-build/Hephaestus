import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Spark } from "@/components/patterns/metrics/Spark";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { ItemReference } from "@/integrations/items/ItemReference";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";

import type { ProviderReference } from "@/api/types.gen";

import type {
	OverviewLinks,
	OverviewPlace,
	OverviewPlaceTable as PlaceTable,
} from "./work-overview";

export interface OverviewPlacesProps extends Pick<
	OverviewLinks,
	"placeLink" | "listLink" | "placesLink"
> {
	/** One table per kind that the selection holds, in the tools' order. */
	tables: readonly PlaceTable[];
	/** How many rows of a kind to show before the link to all of them. */
	limit?: number;
}

/**
 * The repositories, teams, projects, channels and collections of the selection: one tab per kind,
 * named as its tool names it, and one set of columns under all of them. Latest activity first,
 * never ordered by an amount.
 */
export function OverviewPlaces({ tables, limit, ...links }: OverviewPlacesProps) {
	const [first] = tables;
	if (first === undefined) {
		return null;
	}
	const label = tables.map((table) => table.title).join(", ");
	if (tables.length === 1) {
		return (
			<section aria-label={label} className="space-y-3">
				<h3 className="text-lg font-semibold tracking-tight">
					<Kind table={first} />
				</h3>
				<OverviewPlaceTable table={first} limit={limit} {...links} />
			</section>
		);
	}
	return (
		<Tabs defaultValue={first.key} className="gap-3">
			<TabsList variant="line" aria-label={label}>
				{tables.map((table) => (
					<TabsTrigger key={table.key} value={table.key}>
						<Kind table={table} />
					</TabsTrigger>
				))}
			</TabsList>
			{tables.map((table) => (
				<TabsContent key={table.key} value={table.key}>
					<OverviewPlaceTable table={table} limit={limit} {...links} />
				</TabsContent>
			))}
		</Tabs>
	);
}

/** A kind in its tool's word with the tool's mark, because two tools can use the same word. */
function Kind({ table }: { table: PlaceTable }) {
	const Icon = useWorkGlyph("tool", table.provider);
	return (
		<>
			<Icon aria-hidden className="size-4 shrink-0" />
			<span className="sr-only">{byProvider.get(table.provider)?.name ?? table.provider} </span>
			{table.title}
			<span className="font-normal text-muted-foreground tabular-nums">
				{formatNumber(table.total)}
			</span>
		</>
	);
}

export interface OverviewPlaceTableProps extends Pick<
	OverviewLinks,
	"placeLink" | "listLink" | "placesLink"
> {
	table: PlaceTable;
	/** How many rows to show before the link to all of them. */
	limit?: number;
}

/**
 * One kind of one tool: a row for each place with what is open there, where a review is
 * requested, its activity of the last twelve weeks and who was there. A column that the kind
 * does not have is left out, and the others keep their width, so they stand at the same place
 * under every tab. On a narrow surface a row is two lines.
 */
export function OverviewPlaceTable({
	table,
	limit = 8,
	placeLink,
	listLink,
	placesLink,
}: OverviewPlaceTableProps) {
	const rows = table.rows.slice(0, limit);
	const reviews = table.rows.some((row) => row.reviewRequested !== undefined);
	const people = table.rows.some((row) => row.peopleCount !== undefined);
	const name = capitalise(table.noun.one);
	if (rows.length === 0) {
		return <p className="text-sm text-muted-foreground">No {table.noun.many}</p>;
	}
	return (
		<div className="@container space-y-2">
			<ul aria-label={table.title} className="divide-y divide-border @3xl:hidden">
				{rows.map((place) => (
					<li key={place.key} className="py-2.5 first:pt-0">
						<PlaceLine table={table} place={place} placeLink={placeLink} listLink={listLink} />
					</li>
				))}
			</ul>
			<div className="hidden @3xl:block">
				<Table aria-label={table.title}>
					<TableHeader>
						<TableRow variant="static">
							<TableHead pinned className="w-full">
								{name}
							</TableHead>
							{table.openLabel !== undefined && (
								<TableHead numeric className={NUMBER}>
									{table.openLabel}
								</TableHead>
							)}
							{reviews && (
								<TableHead numeric className={NUMBER}>
									Review requested
								</TableHead>
							)}
							<TableHead numeric className={ACTIVITY}>
								Activity (12 weeks)
							</TableHead>
							{people && <TableHead className={PEOPLE}>Active people</TableHead>}
							<TableHead className={LAST}>Last activity</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((place) => (
							<PlaceRow
								key={place.key}
								table={table}
								reviews={reviews}
								people={people}
								place={place}
								placeLink={placeLink}
								listLink={listLink}
							/>
						))}
					</TableBody>
				</Table>
			</div>
			{table.total > rows.length && (
				<p className="text-sm">
					<InlineLink tone="action" render={placesLink?.(table.query)}>
						View all {formatNumber(table.total)} {table.noun.many}
					</InlineLink>
				</p>
			)}
		</div>
	);
}

// The name takes the room that is left, so these columns stand at the same place under every tab.
const NUMBER = "w-40 min-w-40";
const ACTIVITY = "w-48 min-w-48";
const PEOPLE = "w-36 min-w-36";
const LAST = "w-40 min-w-40";

/** A repository, channel or team by its own name with its tool's mark, as a column heading or a row names it. */
export function PlaceName({ reference }: { reference: ProviderReference }) {
	const visible = isVisibleReference(reference) ? reference : undefined;
	const Icon = useWorkGlyph(visible?.kind ?? "tool", visible?.origin.provider);
	const name = ownName(reference);
	if (name === undefined) {
		return <ItemReference to={reference} interactive={false} />;
	}
	return (
		<span className="inline-flex items-center gap-1.5">
			<Icon aria-hidden className="size-4 shrink-0" />
			{name}
		</span>
	);
}

/** Its own name: under its organization or group, the path before it says nothing new. */
function ownName(reference: ProviderReference): string | undefined {
	if (!isVisibleReference(reference)) {
		return undefined;
	}
	return reference.title ?? reference.path?.split("/").at(-1) ?? reference.nativeLabel;
}

function weeksOf(place: OverviewPlace) {
	let total = 0;
	for (const week of place.weeks) {
		total += week;
	}
	const peak = Math.max(0, ...place.weeks);
	return {
		total,
		label:
			peak === 0
				? "No activity in 12 weeks"
				: `Busiest week ${formatNumber(peak)}, this week ${formatNumber(place.weeks.at(-1) ?? 0)}`,
	};
}

type RowProps = { table: PlaceTable; place: OverviewPlace } & Pick<
	OverviewLinks,
	"placeLink" | "listLink"
>;

function PlaceLine({ table, place, placeLink, listLink }: RowProps) {
	const { total, label } = weeksOf(place);
	return (
		<>
			<div className="flex items-center justify-between gap-3">
				<span className="min-w-0 font-medium wrap-anywhere">
					<InlineLink tone="inherit" render={placeLink?.(place.key)}>
						<PlaceName reference={place.reference} />
					</InlineLink>
				</span>
				<span className="flex shrink-0 items-center gap-2 text-sm tabular-nums">
					{formatNumber(total)}
					<Spark values={place.weeks} label={label} lastOpen />
				</span>
			</div>
			<p className="mt-1 flex flex-wrap gap-x-3 text-xs text-muted-foreground">
				{place.parent !== undefined && <span>{place.parent}</span>}
				{place.open !== undefined && place.open > 0 && table.openLabel !== undefined && (
					<InlineLink tone="count" render={listLink?.(`place=${place.key}&state=open`)}>
						{table.openLabel} {formatNumber(place.open)}
					</InlineLink>
				)}
				{place.reviewRequested !== undefined && place.reviewRequested > 0 && (
					<InlineLink
						tone="count"
						render={listLink?.(`place=${place.key}&state=open&waits=review`)}
					>
						Review requested {formatNumber(place.reviewRequested)}
					</InlineLink>
				)}
				<RelativeTime value={place.lastActivityAt} />
			</p>
		</>
	);
}

function PlaceRow({
	table,
	reviews,
	people,
	place,
	placeLink,
	listLink,
}: RowProps & { reviews: boolean; people: boolean }) {
	const { total, label } = weeksOf(place);
	const faces = (place.people ?? []).slice(0, 3);
	return (
		<TableRow>
			<TableCell pinned>
				<div className="max-w-72 min-w-36 font-medium wrap-anywhere whitespace-normal">
					<InlineLink tone="inherit" render={placeLink?.(place.key)}>
						<PlaceName reference={place.reference} />
					</InlineLink>
					{place.parent !== undefined && (
						<span className="block ps-5.5 text-xs font-normal text-muted-foreground">
							{place.parent}
						</span>
					)}
				</div>
			</TableCell>
			{table.openLabel !== undefined && (
				<TableCell numeric>
					{place.open !== undefined && (
						<InlineLink
							tone="count"
							render={place.open > 0 ? listLink?.(`place=${place.key}&state=open`) : undefined}
						>
							{formatNumber(place.open)}
						</InlineLink>
					)}
				</TableCell>
			)}
			{reviews && (
				<TableCell numeric>
					{place.reviewRequested !== undefined && (
						<InlineLink
							tone="count"
							render={
								place.reviewRequested > 0
									? listLink?.(`place=${place.key}&state=open&waits=review`)
									: undefined
							}
						>
							{formatNumber(place.reviewRequested)}
						</InlineLink>
					)}
				</TableCell>
			)}
			<TableCell numeric>
				<span className="inline-flex items-center justify-end gap-2">
					<span className={total === 0 ? "text-muted-foreground" : undefined}>
						{formatNumber(total)}
					</span>
					<Spark values={place.weeks} label={label} lastOpen />
				</span>
			</TableCell>
			{people && (
				<TableCell>
					{place.peopleCount !== undefined && place.peopleCount > 0 && (
						<span className="flex items-center gap-1">
							{faces.map((person) => (
								<ItemReference
									key={person.id}
									to={person.reference}
									level="mark"
									interactive={false}
								/>
							))}
							{place.peopleCount > faces.length && (
								<span className="text-xs text-muted-foreground tabular-nums">
									{faces.length > 0 && "+"}
									{formatNumber(place.peopleCount - faces.length)}
								</span>
							)}
						</span>
					)}
				</TableCell>
			)}
			<TableCell className="text-muted-foreground">
				<RelativeTime value={place.lastActivityAt} />
			</TableCell>
		</TableRow>
	);
}
