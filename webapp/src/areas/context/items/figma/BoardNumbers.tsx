import { millisecondsInDay } from "date-fns/constants";

import type { FigJamInsights } from "@/api/types.gen";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { STAT_TILE_GRID, StatTile, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

/** More days than this leave a bar too thin to read. */
const MOST_BARS = 92;

export interface BoardNumbersProps {
	state: PanelState<{ insights: FigJamInsights }>;
	/** The days of the period. Absent for all of the history. */
	span?: DateSpan;
}

/** The reader's own FigJam boards in numbers: how many, how often submitted, and how many notes. */
export function BoardNumbers({ state, span }: BoardNumbersProps) {
	const BoardGlyph = useWorkGlyph("design.board", "FIGMA");
	const VersionGlyph = useWorkGlyph("design.version", "FIGMA");
	const StickyGlyph = useWorkGlyph("design.sticky", "FIGMA");
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load the numbers of the boards" {...state} />;
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading the numbers of the boards…">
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
	const { boards, submissions, stickies, days } = state.insights;
	const bars = span && barsOf(days, span);
	return (
		<div data-agent-hidden className="@container">
			<div className={STAT_TILE_GRID}>
				<StatTile
					icon={<BoardGlyph aria-hidden className="size-4 shrink-0" />}
					title="Boards"
					value={formatNumber(boards.count)}
					qualifier="that you submitted"
				/>
				<StatTile
					icon={<VersionGlyph aria-hidden className="size-4 shrink-0" />}
					title="Submissions"
					value={formatNumber(submissions)}
					qualifier="of these boards"
				>
					{bars && (
						<BucketBars
							rows={bars}
							bucket="DAY"
							span={span}
							name="Submissions"
							fill="var(--chart-3)"
						/>
					)}
				</StatTile>
				<StatTile
					icon={<StickyGlyph aria-hidden className="size-4 shrink-0" />}
					title="Sticky notes"
					value={formatNumber(stickies)}
					qualifier="in the newest submissions"
				/>
			</div>
		</div>
	);
}

/** One bar for each day of the span. The answer leaves out the days without a submission. */
function barsOf(days: FigJamInsights["days"], { from, to }: DateSpan) {
	const length = Math.round((to.getTime() - from.getTime()) / millisecondsInDay);
	if (length > MOST_BARS) {
		return;
	}
	const counts = new Map(days.map(({ day, submissions }) => [day.getTime(), submissions]));
	return Array.from({ length }, (_, index) => {
		const start = from.getTime() + index * millisecondsInDay;
		return { start, count: counts.get(start) ?? 0 };
	});
}
