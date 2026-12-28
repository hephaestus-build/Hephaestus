import { ChevronRightIcon, type LucideIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { ReviewOverview } from "@/api/types.gen";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { utcBucketWindow } from "@/components/patterns/metrics/time-buckets";
import { InlineLink } from "@/components/ui/inline-link";

export type Timeline = Pick<ReviewOverview, "bucket" | "buckets" | "from" | "to">;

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
	previous?: string;
	timeline?: Timeline;
	rows?: { start: number; count: number | null }[];
	formatValue?: (n: number) => string;
	children: ReactNode;
}

/** One period total, its trend and the states or destinations that explain it. */
export function ActivityRow({
	icon: Icon,
	label,
	value,
	link,
	previous,
	timeline,
	rows,
	formatValue,
	children,
}: ActivityRowProps) {
	const title = (
		<>
			<Icon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
			{label}
		</>
	);
	return (
		<div className="grid min-w-0 items-center gap-x-6 gap-y-2 py-4 text-sm tabular-nums @3xl:grid-cols-[13rem_minmax(0,1fr)_minmax(0,1.45fr)]">
			<div className="flex flex-wrap items-baseline gap-x-3 gap-y-0.5 @3xl:block">
				<h3 className="flex items-center gap-2 font-medium">
					{link ? (
						<InlineLink tone="action" render={link}>
							{title}
							<ChevronRightIcon aria-hidden className="size-3.5 text-muted-foreground" />
						</InlineLink>
					) : (
						title
					)}
				</h3>
				<div className="text-xl font-semibold tracking-tight">{value}</div>
				{previous !== undefined && <div className="text-xs text-muted-foreground">{previous}</div>}
			</div>
			<div className="min-w-0 empty:hidden @3xl:empty:block">
				{timeline && rows && rows.length > 1 && (
					<BucketBars
						name={label}
						bucket={timeline.bucket}
						span={timeline}
						rows={rows}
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
