import type { LucideIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import type { ReviewOverview } from "@/api/types.gen";
import { type CardFigure, FigureRow } from "@/areas/reviews/admin/practice-reviews/CardFigures";
import { BucketBars, type BucketBarsProps } from "@/components/patterns/metrics/BucketBars";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";

export interface ActivityCardProps {
	icon: LucideIcon;
	title: string;
	/** What the bars count, in the words of a tooltip: "Reviews", "AI spend". */
	measure: string;
	/** The words after the figure, where the title does not say what it counts. */
	unit?: string;
	/** Opens the page with every day and every part of this measure. */
	link: ReactElement;
	/** Opens that page at one day. */
	linkForDay: (start: Date) => ReactElement;
	value: string;
	/** The same figure of the period before. */
	before?: string;
	overview: Pick<ReviewOverview, "bucket" | "from" | "to">;
	bars: BucketBarsProps["rows"];
	previous?: { label: string; counts: (number | null)[] };
	formatValue?: (value: number) => string;
	figures: readonly CardFigure[];
	/** A second part of the card, under a line. */
	children?: ReactNode;
}

/** One measure of the period: its figure, its days, and the few numbers that explain it. */
export function ActivityCard({
	icon: Icon,
	title,
	measure,
	unit,
	link,
	linkForDay,
	value,
	before,
	overview,
	bars,
	previous,
	formatValue,
	figures,
	children,
}: ActivityCardProps) {
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle
					render={
						<h3 className="flex items-center gap-2">
							<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
							<InlineLink render={link}>{title}</InlineLink>
						</h3>
					}
				/>
			</CardHeader>
			<CardContent className="grid gap-2">
				<p className="flex flex-wrap items-baseline gap-x-2 text-muted-foreground tabular-nums">
					<span className="text-2xl leading-none font-semibold tracking-tight text-foreground">
						{value}
					</span>
					<span>
						{[unit, before !== undefined && `${before} before`].filter(Boolean).join(" · ")}
					</span>
				</p>
				<BucketBars
					name={measure}
					rows={bars}
					bucket={overview.bucket}
					span={overview}
					fill="color-mix(in oklab, var(--color-chart-3) 65%, transparent)"
					previous={previous?.counts}
					previousLabel={previous?.label}
					formatValue={formatValue}
					linkFor={(start) => linkForDay(new Date(start))}
					showPeak={bars.filter(({ count }) => count !== 0).length > 1}
					inspectable
				/>
				<FigureRow label={`${title} in numbers`} figures={figures} />
				{children != null && <div className="mt-1 border-t pt-3">{children}</div>}
			</CardContent>
		</Card>
	);
}
