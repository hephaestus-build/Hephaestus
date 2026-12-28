import { cn } from "cn";

import { ArrowDownIcon, ArrowUpIcon, type LucideIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";

import { BucketBars, type BucketBarsProps } from "@/components/patterns/metrics/BucketBars";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import type { Timeline } from "./review-timeline";

interface ActivityRowProps {
	icon: LucideIcon;
	label: string;
	value: string;
	link?: ReactElement;
	comparison?: { current: number; prior: number; period: string };
	accessory?: ReactNode;
	layout?: "column" | "row";
	scaleMax?: number;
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
	scaleMax,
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
	const showTrend = timeline !== undefined && rows !== undefined && rows.length > 1;
	return (
		<div
			className={cn(
				"min-w-0 text-sm tabular-nums",
				column ? "@container space-y-3" : "grid items-center gap-x-6 gap-y-3 py-5",
				!column &&
					(showTrend
						? "@4xl:grid-cols-[11rem_minmax(0,1fr)_minmax(0,1.45fr)]"
						: "@4xl:grid-cols-[11rem_minmax(0,1fr)]"),
			)}
		>
			<div
				className={cn(
					"flex flex-wrap items-center gap-x-3 gap-y-1",
					!column && "@4xl:flex-col @4xl:items-start @4xl:gap-y-0.5",
				)}
			>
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
				{accessory != null && (
					<div className={cn("ms-auto", !column && "@4xl:ms-0")}>{accessory}</div>
				)}
			</div>
			{showTrend && (
				<div className="min-w-0">
					<BucketBars
						scaleMax={scaleMax}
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
				</div>
			)}
			<div className="@container min-w-0 space-y-2">{children}</div>
		</div>
	);
}
