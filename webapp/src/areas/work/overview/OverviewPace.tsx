import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { Delta } from "@/components/patterns/metrics/Delta";
import { StatTile } from "@/components/patterns/metrics/StatTile";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import { InlineLink } from "@/components/ui/inline-link";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";

import type { OverviewLinks, OverviewMeasure } from "./work-overview";

export interface OverviewPaceProps extends Pick<OverviewLinks, "listLink"> {
	measures: readonly OverviewMeasure[];
	span: DateSpan;
	/** The period before, as a comparison ends: "the 30 days before". */
	previous: string;
}

/**
 * How much happened in the period, one tile per measure of one tool, in that tool's words. The
 * tiles never add up across tools: a thread and a merged pull request are not the same unit.
 */
export function OverviewPace({ measures, span, previous, listLink }: OverviewPaceProps) {
	return (
		<div className="@container">
			<ul className="grid grid-cols-2 gap-3 @2xl:grid-cols-4">
				{measures.map((measure) => (
					<li key={measure.key} className="flex">
						<PaceTile measure={measure} span={span} previous={previous} listLink={listLink} />
					</li>
				))}
			</ul>
		</div>
	);
}

function PaceTile({
	measure,
	span,
	previous,
	listLink,
}: { measure: OverviewMeasure } & Omit<OverviewPaceProps, "measures">) {
	const Icon = useWorkGlyph(measure.kind, measure.provider);
	const tool = byProvider.get(measure.provider)?.name ?? measure.provider;
	return (
		<StatTile
			variant={measure.total === 0 ? "muted" : undefined}
			icon={<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />}
			title={
				<span className="min-w-0">
					{measure.label}
					<span className="sr-only"> on {tool}</span>
				</span>
			}
			value={
				<InlineLink
					tone="inherit"
					render={measure.total > 0 ? listLink?.(measure.query) : undefined}
				>
					{formatNumber(measure.total)}
				</InlineLink>
			}
			detail={<Delta current={measure.total} previous={measure.previous} period={previous} />}
		>
			<BucketBars
				rows={measure.buckets}
				bucket={measure.bucket}
				span={span}
				name={measure.label}
				fill="var(--color-chart-3)"
			/>
		</StatTile>
	);
}
