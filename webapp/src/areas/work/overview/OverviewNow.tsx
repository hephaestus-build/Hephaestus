import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemReference } from "@/integrations/items/ItemReference";

import type { OverviewLinks, OverviewNowRow } from "./work-overview";

export interface OverviewNowProps extends Pick<OverviewLinks, "personLink" | "itemLink"> {
	rows: readonly OverviewNowRow[];
	/** How many people to show. The rest are on the People view. */
	limit?: number;
}

/**
 * Who works on what now: one line per person with the piece of work they last touched, latest
 * first. No count stands beside a name, so the list cannot be read as a ranking.
 */
export function OverviewNow({ rows, limit = 6, personLink, itemLink }: OverviewNowProps) {
	return (
		<ul className="divide-y divide-border">
			{rows.slice(0, limit).map((row) => (
				<li
					key={row.person.id}
					className="grid grid-cols-[auto_minmax(0,1fr)_auto] items-center gap-x-3 py-2 first:pt-0 last:pb-0"
				>
					<p className="col-span-2 min-w-0 text-sm">
						<span className="font-medium">
							<InlineLink render={personLink?.(row.person.login)}>
								<ItemReference to={row.person.reference} level="named" interactive={false} />
							</InlineLink>
						</span>{" "}
						<span className="text-muted-foreground">{row.verb}</span>
						<span className="mt-0.5 line-clamp-2 block">
							<InlineLink render={itemLink?.(row.item.id)}>
								<ItemReference to={row.item.reference} level="named" interactive={false} />
							</InlineLink>
						</span>
					</p>
					<span className="self-start text-xs whitespace-nowrap text-muted-foreground">
						<RelativeTime value={row.at} />
					</span>
				</li>
			))}
		</ul>
	);
}
