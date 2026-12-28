import { cn } from "cn";

import { TrendingDownIcon, TrendingUpIcon, type LucideIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";

import { BucketBars, type BucketBarsProps } from "@/components/patterns/metrics/BucketBars";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

type Timeline = NonNullable<BucketBarsProps["span"]> & Pick<BucketBarsProps, "bucket">;

interface ActivityRowProps {
	icon: LucideIcon;
	label: string;
	value: string;
	link?: ReactElement;
	comparison?: { current: number; prior: number; period: string };
	accessory?: ReactNode;
	scaleMax?: number;
	timeline?: Timeline;
	rows?: BucketBarsProps["rows"];
	linkFor?: BucketBarsProps["linkFor"];
	formatValue?: (n: number) => string;
	align?: "start" | "center";
	markers?: ReactNode;
	missingLabel?: string;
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
	scaleMax,
	timeline,
	rows,
	linkFor,
	formatValue,
	align = "center",
	markers,
	missingLabel,
	children,
}: ActivityRowProps) {
	const change = comparison && comparison.current - comparison.prior;
	const Direction = change !== undefined && change > 0 ? TrendingUpIcon : TrendingDownIcon;
	const format = formatValue ?? String;

	const showTrend = timeline !== undefined && rows !== undefined && rows.length > 0;
	return (
		<div
			className={cn(
				"grid min-w-0 gap-x-6 gap-y-3 py-4 text-sm tabular-nums first:pt-0 last:pb-0",
				align === "start" ? "items-start" : "items-center",
				showTrend
					? "@4xl:grid-cols-[11rem_minmax(0,1fr)_minmax(0,1.45fr)]"
					: "@4xl:grid-cols-[11rem_minmax(0,1fr)]",
			)}
		>
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1 @4xl:flex-col @4xl:items-start @4xl:gap-y-1">
				<h4 className="flex items-center gap-2 font-semibold">
					<Icon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
					{link ? <InlineLink render={link}>{label}</InlineLink> : label}
				</h4>
				<div className="flex flex-wrap items-center gap-x-1 gap-y-0.5">
					<span className="text-xl font-semibold tracking-tight">{value}</span>
					{comparison &&
						change !== undefined &&
						change !== 0 &&
						format(comparison.current) !== format(comparison.prior) && (
							<Tooltip toggleable type="description">
								<TooltipTrigger
									aria-label={`${label}, ${change > 0 ? "up" : "down"} ${format(Math.abs(change))}`}
									render={<Button variant="ghost" size="xs" className="text-muted-foreground" />}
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
				{accessory != null && (
					<div className="ms-auto text-xs text-muted-foreground @max-xs:basis-full @4xl:ms-0">
						{accessory}
					</div>
				)}
			</div>
			{showTrend && (
				<div className="relative min-w-0">
					<BucketBars
						scaleMax={scaleMax}
						name={label}
						bucket={timeline.bucket}
						span={timeline}
						rows={rows}
						linkFor={linkFor}
						fill="var(--color-muted-foreground)"
						withheldLabel={missingLabel ?? "Unavailable"}
						inspectable
						formatValue={formatValue}
					/>
					{markers}
				</div>
			)}
			<div className="@container min-w-0 space-y-2 @4xl:min-h-13">{children}</div>
		</div>
	);
}
