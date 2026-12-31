import { millisecondsInDay } from "date-fns/constants";
import type { ReactElement, ReactNode } from "react";

import type { OutlineInsights, WorkCount } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { STAT_TILE_GRID, StatTile, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import {
	type DateSpan,
	deltaPhrase,
	utcStartLabel,
} from "@/components/patterns/metrics/time-buckets";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { ItemReference } from "@/integrations/items/ItemReference";
import { useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

/** More days than this leave a bar too thin to read. */
const MOST_BARS = 92;

export interface DocumentNumbersProps {
	state: PanelState<{
		/** The documents that were published or revised in the period of the page. */
		period: OutlineInsights;
		/** All documents as they are now. */
		now: OutlineInsights;
	}>;
	/** The days of the period. Absent for all of the history. */
	span?: DateSpan;
	/** The period before, as a sentence names it: "the previous 30 days". */
	previous?: string;
	/** The list of the documents that a number counts, by the query of that number. */
	listLink: (query: string) => ReactElement;
}

/** Outline in numbers: what changed in the period, what waits for an answer, and what went quiet. */
export function DocumentNumbers({ state, span, previous, listLink }: DocumentNumbersProps) {
	const now = useNow();
	const DocumentGlyph = useWorkGlyph("docs.document", "OUTLINE");
	const CommentGlyph = useWorkGlyph("docs.comment", "OUTLINE");
	const RevisionGlyph = useWorkGlyph("docs.revision", "OUTLINE");
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load the numbers of the documents" {...state} />;
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading the numbers of the documents…">
				<div className="@container">
					<div className={STAT_TILE_GRID}>
						<StatTileSkeleton />
						<StatTileSkeleton />
						<StatTileSkeleton />
					</div>
				</div>
			</LoadingRegion>
		);
	}
	const { documents, days } = state.period;
	const { unresolved, quiet, quietSince, collections } = state.now;
	const before = documents.before?.count;
	const quietLabel = `Not edited since ${utcStartLabel(quietSince, "DAY", now)}`;
	const bars = span && barsOf(days, span);
	const count = (value: WorkCount): ReactNode => (
		<InlineLink tone="count" render={value.count > 0 ? listLink(value.query) : undefined}>
			{formatNumber(value.count)}
		</InlineLink>
	);
	return (
		<div data-agent-hidden className="space-y-6">
			<div className="@container">
				<div className={STAT_TILE_GRID}>
					<StatTile
						icon={<RevisionGlyph aria-hidden className="size-4 shrink-0" />}
						title="Published or revised"
						value={formatNumber(documents.count)}
						qualifier={documentsWord(documents)}
						detail={
							before !== undefined &&
							previous !== undefined && (
								<p className="text-xs text-muted-foreground">
									{deltaPhrase(documents.count, before, previous)}
								</p>
							)
						}
					>
						{bars && (
							<BucketBars
								rows={bars}
								bucket="DAY"
								span={span}
								name="Documents"
								fill="var(--chart-3)"
							/>
						)}
					</StatTile>
					{unresolved && (
						<StatTile
							icon={<CommentGlyph aria-hidden className="size-4 shrink-0" />}
							title="Unresolved comments"
							value={count(unresolved)}
							qualifier={documentsWord(unresolved)}
						/>
					)}
					<StatTile
						icon={<DocumentGlyph aria-hidden className="size-4 shrink-0" />}
						title={quietLabel}
						value={count(quiet)}
						qualifier={documentsWord(quiet)}
					/>
				</div>
			</div>
			{collections.length > 0 && (
				<Section title="Collections">
					<Table aria-label="Collections">
						<TableHeader>
							<TableRow variant="static">
								<TableHead pinned className="w-full">
									Collection
								</TableHead>
								<TableHead numeric>Documents</TableHead>
								<TableHead numeric>Unresolved comments</TableHead>
								<TableHead numeric>{quietLabel}</TableHead>
								<TableHead>Last edited</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{collections.map((collection) => (
								<TableRow key={collection.collectionId}>
									<TableCell pinned className="min-w-36 whitespace-normal">
										<ItemReference to={collection.reference} level="named" />
									</TableCell>
									<TableCell numeric>{count(collection.documents)}</TableCell>
									<TableCell numeric>
										{collection.unresolved && count(collection.unresolved)}
									</TableCell>
									<TableCell numeric>{count(collection.quiet)}</TableCell>
									<TableCell className="text-muted-foreground">
										<RelativeTime value={collection.lastEditedAt} />
									</TableCell>
								</TableRow>
							))}
						</TableBody>
					</Table>
				</Section>
			)}
		</div>
	);
}

function documentsWord({ count }: WorkCount) {
	return count === 1 ? "document" : "documents";
}

/** One bar for each day of the span. The answer leaves out the days on which nothing changed. */
function barsOf(days: OutlineInsights["days"], { from, to }: DateSpan) {
	const length = Math.round((to.getTime() - from.getTime()) / millisecondsInDay);
	if (length > MOST_BARS) {
		return;
	}
	const counts = new Map(days.map(({ day, documents }) => [day.getTime(), documents.count]));
	return Array.from({ length }, (_, index) => {
		const start = from.getTime() + index * millisecondsInDay;
		return { start, count: counts.get(start) ?? 0 };
	});
}
