import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemReference } from "@/integrations/items/ItemReference";
import { formatNumber } from "@/lib/numbers";

import type { OverviewLinks, OverviewNewcomer } from "./work-overview";

export interface OverviewNewcomersProps extends Pick<OverviewLinks, "personLink" | "itemLink"> {
	rows: readonly OverviewNewcomer[];
	/** How many people contributed for the first time this year. */
	thisYear: number;
	limit?: number;
}

/** People whose first contribution is in the period, each with that contribution: someone to welcome. */
export function OverviewNewcomers({
	rows,
	thisYear,
	limit = 4,
	personLink,
	itemLink,
}: OverviewNewcomersProps) {
	return (
		<div className="space-y-3">
			<ul className="space-y-2.5">
				{rows.slice(0, limit).map((row) => (
					<li key={row.person.id}>
						<p className="min-w-0 text-sm">
							<span className="font-medium">
								<InlineLink render={personLink?.(row.person.login)}>
									<ItemReference to={row.person.reference} level="named" interactive={false} />
								</InlineLink>
							</span>{" "}
							<span className="text-xs text-muted-foreground">
								<RelativeTime value={row.at} />
							</span>
							<span className="mt-0.5 line-clamp-2 block">
								<InlineLink tone="muted" render={itemLink?.(row.first.id)}>
									<ItemReference to={row.first.reference} level="named" interactive={false} />
								</InlineLink>
							</span>
						</p>
					</li>
				))}
			</ul>
			{thisYear > 0 && (
				<p className="text-xs text-muted-foreground">
					{formatNumber(thisYear)} {thisYear === 1 ? "person" : "people"} contributed for the first
					time this year
				</p>
			)}
		</div>
	);
}
