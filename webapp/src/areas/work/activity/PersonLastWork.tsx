import type { ActivityLastWork } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ItemReference } from "@/integrations/items/ItemReference";

import { goneWork } from "./activity-kind-defs";

export interface PersonLastWorkProps {
	lastWork: ActivityLastWork;
}

/**
 * The pull request or issue that a person worked on last in the period, as a link to it at the
 * provider, with where it is and when that was. Work that is gone from the provider keeps its time.
 * On a phone it takes the room that the page and the pinned name leave in the table.
 */
export function PersonLastWork({ lastWork: { work, occurredAt } }: PersonLastWorkProps) {
	return (
		<div className="grid w-[calc(100vw-14.5rem)] min-w-0 gap-1 whitespace-normal sm:w-72">
			{work ? (
				<ItemReference to={work.reference} level="placed" />
			) : (
				<span className="text-muted-foreground">{goneWork([])}</span>
			)}
			<span className="text-xs text-muted-foreground">
				<RelativeTime value={occurredAt} />
			</span>
		</div>
	);
}
