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
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { byProvider } from "@/domain/integrations/registry";
import { formatNumber } from "@/lib/numbers";

import type { OverviewLinks, OverviewMeasure } from "./work-overview";

export interface OverviewMeasuresProps extends Pick<OverviewLinks, "listLink"> {
	measures: readonly OverviewMeasure[];
	/** The headings of the two counts: "Last 30 days", "Previous 30 days". */
	period: string;
	previous: string;
}

/** A measure draws at most this many bars: more of them in a cell are a texture. */
const BARS = 15;

/**
 * What each tool counted in the period, one row per count of one tool in that tool's words,
 * with the count of the previous period and its shape over the period. The rows never add up: a
 * message and a closed issue are not the same unit. Each tool's name stands over its rows. A
 * measure with nothing in both periods has no row.
 */
export function OverviewMeasures({ measures, period, previous, listLink }: OverviewMeasuresProps) {
	const rows = measures.filter((measure) => measure.total > 0 || (measure.previous ?? 0) > 0);
	const hasBefore = rows.some((measure) => measure.previous !== undefined);
	const tools = [...new Set(rows.map((measure) => measure.provider))];
	return (
		<Table aria-label="Activity">
			<TableHeader>
				<TableRow variant="static">
					<TableHead pinned>
						<span className="sr-only">Measure</span>
					</TableHead>
					<TableHead numeric className="wrap-normal whitespace-normal">
						{period}
					</TableHead>
					{hasBefore && (
						<TableHead numeric className="wrap-normal whitespace-normal">
							{previous}
						</TableHead>
					)}
				</TableRow>
			</TableHeader>
			{tools.map((provider) => (
				<TableBody key={provider}>
					<Tool provider={provider} columns={hasBefore ? 3 : 2} />
					{rows
						.filter((measure) => measure.provider === provider)
						.map((measure) => (
							<Measure
								key={measure.key}
								measure={measure}
								hasBefore={hasBefore}
								listLink={listLink}
							/>
						))}
				</TableBody>
			))}
		</Table>
	);
}

/** The tool's name over its rows, so that no count is read as another tool's. */
function Tool({ provider, columns }: { provider: string; columns: number }) {
	const Icon = useWorkGlyph("tool", provider);
	return (
		<TableRow variant="static">
			<TableHead scope="rowgroup" colSpan={columns}>
				<span className="flex items-center gap-1.5 text-xs">
					<Icon aria-hidden className="size-3.5 shrink-0" />
					{byProvider.get(provider)?.name ?? provider}
				</span>
			</TableHead>
		</TableRow>
	);
}

/**
 * The highest bucket of each equal run, so that at most {@link BARS} are left. Never their sum: a
 * piece of work that was active on two days counts in both.
 */
function bars(buckets: OverviewMeasure["buckets"]): number[] {
	const run = Math.ceil(buckets.length / BARS);
	const out: number[] = [];
	for (let start = 0; start < buckets.length; start += run) {
		out.push(Math.max(...buckets.slice(start, start + run).map(({ count }) => count)));
	}
	return out;
}

function Measure({
	measure,
	hasBefore,
	listLink,
}: { measure: OverviewMeasure; hasBefore: boolean } & Pick<OverviewLinks, "listLink">) {
	const Icon = useWorkGlyph(measure.kind, measure.provider);
	const values = bars(measure.buckets);
	return (
		<TableRow variant="static">
			<TableCell pinned>
				<span className="flex items-center gap-1.5 font-medium">
					<Icon aria-hidden className="size-4 shrink-0" />
					{measure.label}
				</span>
			</TableCell>
			<TableCell numeric>
				<span className="inline-flex items-center justify-end gap-2">
					<span className="font-semibold">
						<InlineLink
							tone="inherit"
							render={measure.total > 0 ? listLink?.(measure.query) : undefined}
						>
							{formatNumber(measure.total)}
						</InlineLink>
					</span>
					<Spark
						values={values}
						label={`At most ${formatNumber(Math.max(0, ...values))} in one ${measure.bucket.toLowerCase()}`}
					/>
				</span>
			</TableCell>
			{hasBefore && (
				<TableCell numeric className="text-muted-foreground">
					{measure.previous === undefined ? "" : formatNumber(measure.previous)}
				</TableCell>
			)}
		</TableRow>
	);
}
