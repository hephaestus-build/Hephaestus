import { cn } from "cn";
import { millisecondsInDay } from "date-fns/constants";
import { ArrowDownIcon, ArrowUpIcon, type LucideIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { ReviewOverview, MentoringActivity, PeriodUsage } from "@/api/types.gen";
import { BucketBars, type BucketBarsProps } from "@/components/patterns/metrics/BucketBars";
import { utcBucketWindow } from "@/components/patterns/metrics/time-buckets";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

export type Timeline = Pick<ReviewOverview, "bucket" | "from" | "to"> & {
	buckets: { start: Date }[];
};

/** The all-time review query starts at the first review. Calls and turns can predate it. */
export function runTimeline(
	overview: ReviewOverview | undefined,
	activity: MentoringActivity | undefined,
	usage: PeriodUsage | undefined,
	scope: { from?: Date; to?: Date },
): Timeline | undefined {
	const to = overview?.to ?? scope.to ?? activity?.asOf ?? usage?.to;
	if (!to) {
		return undefined;
	}
	let from = scope.from ?? to;
	if (!scope.from) {
		for (const rows of [activity?.days ?? [], usage?.models ?? []]) {
			for (const row of rows) {
				if (row.day < from) {
					from = row.day;
				}
			}
		}
	}
	if (overview && from >= overview.from) {
		return overview;
	}
	if (from >= to) {
		return undefined;
	}
	const days = (to.getTime() - from.getTime()) / millisecondsInDay;
	const timeline: Timeline = { from, to, bucket: "DAY", buckets: [] };
	const start = new Date(from);
	if (days > 184) {
		timeline.bucket = "MONTH";
		start.setUTCDate(1);
	} else if (days > 31) {
		timeline.bucket = "WEEK";
		start.setUTCDate(start.getUTCDate() - ((start.getUTCDay() + 6) % 7));
	}
	for (let date = start; date < to; date = utcBucketWindow(date, timeline.bucket).to) {
		timeline.buckets.push({ start: date });
	}
	return timeline;
}

export function byDate<T extends { day: Date }>(
	timeline: Timeline,
	rows: T[],
	measure: (rows: T[]) => number | null,
) {
	return timeline.buckets.map(({ start }) => {
		const { from, to } = utcBucketWindow(start, timeline.bucket, timeline);
		return {
			start: start.getTime(),
			count: measure(rows.filter(({ day }) => day >= from && day < to)),
		};
	});
}

interface ActivityRowProps {
	icon: LucideIcon;
	label: string;
	value: string;
	link?: ReactElement;
	comparison?: { current: number; prior: number; period: string };
	accessory?: ReactNode;
	layout?: "column" | "row";
	timeline?: Timeline;
	rows?: BucketBarsProps["rows"];
	linkFor?: BucketBarsProps["linkFor"];
	formatValue?: (n: number) => string;
	children: ReactNode;
}

/** One period total, its trend and the states or destinations that explain it. */
export function ActivityRow({
	icon: Icon,
	label,
	value,
	link,
	comparison,
	accessory,
	layout = "row",
	timeline,
	rows,
	linkFor,
	formatValue,
	children,
}: ActivityRowProps) {
	const title = (
		<>
			<Icon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
			{label}
		</>
	);
	const change = comparison && comparison.current - comparison.prior;
	const Direction = change !== undefined && change > 0 ? ArrowUpIcon : ArrowDownIcon;
	const format = formatValue ?? String;
	const column = layout === "column";
	return (
		<div
			className={cn(
				"min-w-0 text-sm tabular-nums",
				column
					? "@container space-y-3"
					: "grid items-center gap-x-6 gap-y-2 py-4 @3xl:grid-cols-[13rem_minmax(0,1fr)_minmax(0,1.45fr)]",
			)}
		>
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
				<h3 className="flex items-center gap-2 font-semibold">
					{link ? (
						<InlineLink tone="action" render={link}>
							{title}
						</InlineLink>
					) : (
						title
					)}
				</h3>
				<div className="flex items-center gap-1">
					<span className="text-xl font-semibold tracking-tight">{value}</span>
					{comparison &&
						change !== undefined &&
						change !== 0 &&
						format(comparison.current) !== format(comparison.prior) && (
							<Tooltip toggleable type="description">
								<TooltipTrigger
									aria-label={`${label}, ${change > 0 ? "up" : "down"} ${format(Math.abs(change))}`}
									render={<Button variant="ghost" size="xs" />}
								>
									<Direction aria-hidden className="size-3.5" />
									{format(Math.abs(change))}
								</TooltipTrigger>
								<TooltipContent>
									{format(comparison.prior)} in {comparison.period}
								</TooltipContent>
							</Tooltip>
						)}
				</div>
				{accessory != null && <div className="ms-auto">{accessory}</div>}
			</div>
			<div className="min-w-0 empty:hidden @3xl:empty:block">
				{timeline && rows && rows.length > 1 && (
					<BucketBars
						name={label}
						bucket={timeline.bucket}
						span={timeline}
						rows={rows}
						linkFor={linkFor}
						fill="var(--color-muted-foreground)"
						withheldLabel="Unavailable"
						inspectable
						formatValue={formatValue}
					/>
				)}
			</div>
			<div className="min-w-0 space-y-1.5">{children}</div>
		</div>
	);
}
