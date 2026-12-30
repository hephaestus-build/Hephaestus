import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemReference } from "@/integrations/items/ItemReference";
import { formatNumber } from "@/lib/numbers";

import { OverviewWork } from "./OverviewWork";
import type { OverviewLinks, OverviewNewcomer } from "./work-overview";

export interface OverviewNewcomersProps extends Pick<OverviewLinks, "personLink" | "itemLink"> {
	rows: readonly OverviewNewcomer[];
	/** How many first contributions a longer time has: `{ count: 9, period: "this year" }`. */
	total?: { count: number; period: string };
	limit?: number;
}

/**
 * People whose first recorded contribution here falls in the period, each with that contribution
 * as its tool draws it: someone to welcome.
 */
export function OverviewNewcomers({
	rows,
	total,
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
							{row.first !== undefined && (
								<span className="mt-0.5 flex min-w-0">
									<OverviewWork item={row.first} itemLink={itemLink} />
								</span>
							)}
						</p>
					</li>
				))}
			</ul>
			{total !== undefined && total.count > 0 && (
				<p className="text-xs text-muted-foreground">
					<span className="font-medium text-foreground tabular-nums">
						{formatNumber(total.count)}
					</span>{" "}
					{total.period}
				</p>
			)}
		</div>
	);
}
