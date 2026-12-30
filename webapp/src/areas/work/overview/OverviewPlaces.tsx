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
import { ItemReference } from "@/integrations/items/ItemReference";
import { useWorkGlyph } from "@/integrations/registry";
import { isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";

import { cn } from "cn";

import type { OverviewLinks, OverviewPlace, OverviewPlaces as Places } from "./work-overview";

export interface OverviewPlacesProps extends Pick<OverviewLinks, "placeLink" | "listLink"> {
	places: Places;
	/** How many places to show before the rest fold into one line. */
	limit?: number;
}

/**
 * Where the work happens, in each tool's own nesting: one row per place with its events of the
 * last twelve weeks as a number and a shape, what is open, what waits, and who was there. The
 * order is the tools' own, never by amount. Each row's shape has its own scale, which the column
 * says, so a shape is never read against the row above. Places without an event for a long time
 * fold into one line.
 */
export function OverviewPlaces({ places, limit, placeLink, listLink }: OverviewPlacesProps) {
	const rows = limit === undefined ? places.rows : places.rows.slice(0, limit);
	return (
		<div className="space-y-2">
			<Table aria-label="Places">
				<TableHeader>
					<TableRow variant="static">
						<TableHead pinned>Place</TableHead>
						<TableHead numeric>
							12 weeks
							<span className="sr-only">, each row on its own scale</span>
						</TableHead>
						<TableHead numeric>Open</TableHead>
						<TableHead numeric>Waiting</TableHead>
						<TableHead>People</TableHead>
						<TableHead>Last event</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{rows.map((place) => (
						<PlaceRow key={place.key} place={place} placeLink={placeLink} listLink={listLink} />
					))}
				</TableBody>
			</Table>
			<p className="text-xs text-muted-foreground">
				Each row’s bars have their own scale.
				{rows.length < places.rows.length && (
					<> {formatNumber(places.rows.length - rows.length)} more places with activity.</>
				)}
				{places.quiet.count > 0 && (
					<>
						{" "}
						<InlineLink tone="count" render={listLink?.(places.quiet.query)}>
							{formatNumber(places.quiet.count)} quiet for more than{" "}
							{formatNumber(places.quiet.days)} days
						</InlineLink>
					</>
				)}
			</p>
		</div>
	);
}

/** The name of the place itself: under its organization or group, the path before it says nothing new. */
function ownName(place: OverviewPlace): string | undefined {
	const { reference } = place;
	if (!isVisibleReference(reference)) {
		return undefined;
	}
	return reference.title ?? reference.path?.split("/").at(-1) ?? reference.nativeLabel;
}

function PlaceRow({
	place,
	placeLink,
	listLink,
}: { place: OverviewPlace } & Pick<OverviewLinks, "placeLink" | "listLink">) {
	const group = place.weeks.length === 0;
	const visible = isVisibleReference(place.reference) ? place.reference : undefined;
	const Icon = useWorkGlyph(visible?.kind ?? "tool", visible?.origin.provider);
	const name = ownName(place);
	const peak = Math.max(0, ...place.weeks);
	let total = 0;
	for (const week of place.weeks) {
		total += week;
	}
	return (
		<TableRow variant={group ? "static" : "default"}>
			<TableCell pinned>
				<div
					className={cn(
						"flex max-w-72 min-w-36 items-start gap-2 wrap-anywhere whitespace-normal",
						place.depth === 1 && "ps-4",
						place.depth >= 2 && "ps-8",
						group ? "text-xs font-medium text-muted-foreground" : "font-medium",
					)}
				>
					{name === undefined ? (
						<ItemReference to={place.reference} />
					) : (
						<>
							<Icon aria-hidden className="mt-0.5 size-4 shrink-0" />
							<span className="min-w-0">
								<InlineLink tone="inherit" render={placeLink?.(place.key)}>
									{name}
								</InlineLink>
								{place.coverage !== undefined && (
									<span className="block text-xs font-normal text-muted-foreground">
										{place.coverage}
									</span>
								)}
							</span>
						</>
					)}
				</div>
			</TableCell>
			<TableCell numeric>
				{!group && (
					<span className="inline-flex items-center justify-end gap-2">
						<span className={cn(total === 0 && "text-muted-foreground")}>
							{formatNumber(total)}
						</span>
						<Spark
							values={place.weeks}
							label={
								peak === 0
									? "No events in 12 weeks"
									: `Busiest week ${formatNumber(peak)}, this week ${formatNumber(place.weeks.at(-1) ?? 0)}`
							}
							lastOpen
						/>
					</span>
				)}
			</TableCell>
			<TableCell numeric>
				{!group && place.open !== undefined && (
					<InlineLink
						tone="count"
						render={place.open > 0 ? listLink?.(`where=${place.key}&state=open`) : undefined}
					>
						{formatNumber(place.open)}
					</InlineLink>
				)}
			</TableCell>
			<TableCell numeric>
				{!group && (
					<InlineLink
						tone="count"
						render={place.waiting > 0 ? listLink?.(`where=${place.key}&waiting`) : undefined}
					>
						{formatNumber(place.waiting)}
					</InlineLink>
				)}
			</TableCell>
			<TableCell>
				{!group && place.peopleCount > 0 && (
					<span className="flex items-center gap-1">
						{place.people.slice(0, 3).map((person) => (
							<ItemReference
								key={person.id}
								to={person.reference}
								level="mark"
								interactive={false}
							/>
						))}
						{place.peopleCount > 3 && (
							<span className="text-xs text-muted-foreground tabular-nums">
								+{formatNumber(place.peopleCount - 3)}
							</span>
						)}
					</span>
				)}
			</TableCell>
			<TableCell className="text-muted-foreground">
				{!group && <RelativeTime value={place.lastEventAt} />}
			</TableCell>
		</TableRow>
	);
}
