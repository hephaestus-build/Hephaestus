import { CircleAlertIcon } from "lucide-react";

import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import type { LaneSelection } from "@/components/patterns/metrics/DayLanes";
import { InlineLink } from "@/components/ui/inline-link";

import type { NewsItem } from "./overview-news";

/** What is worth knowing about the period, each sentence with the days or the records that prove it. */
export function OverviewNews({
	news,
	unit,
	covers,
	quiet,
	workspaceSlug,
	onShowDays,
}: {
	news: readonly NewsItem[];
	unit: string;
	/** Names the period where the range control names another one, as with Today. */
	covers?: string;
	/** The sentences step back while the figures show selected days. They keep their size. */
	quiet: boolean;
	workspaceSlug: string;
	onShowDays: (days: LaneSelection) => void;
}) {
	if (news.length === 0) {
		return null;
	}
	return (
		<div className="grid gap-1">
			{covers != null && <p className="text-sm text-muted-foreground">{covers}</p>}
			<ul aria-label="Highlights" className="grid gap-1.5 text-base text-pretty @2xl:text-lg">
				{news.map(({ key, text, problem, days, records }) => (
					<li key={key} className="flex items-baseline gap-2">
						{problem && (
							<CircleAlertIcon
								aria-hidden
								className="size-4 shrink-0 translate-y-0.5 text-destructive"
							/>
						)}
						<span>
							<span className={quiet ? "text-muted-foreground" : "font-medium"}>{text}</span>{" "}
							<span className="inline-flex gap-x-3 text-sm">
								{days && (
									<InlineLink tone="prose" onClick={() => onShowDays(days)}>
										{days.from === days.to ? `Show ${unit}` : `Show ${unit}s`}
									</InlineLink>
								)}
								{records && (
									<InlineLink
										tone="prose"
										render={<ReviewListLink workspaceSlug={workspaceSlug} destination={records} />}
									>
										Open {records.list}
									</InlineLink>
								)}
							</span>
						</span>
					</li>
				))}
			</ul>
		</div>
	);
}
