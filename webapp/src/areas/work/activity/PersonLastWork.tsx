import type { ActivityLastWork } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ItemReference } from "@/integrations/items/ItemReference";
import { WorkReference } from "@/integrations/items/WorkRow";

import { goneWork } from "./activity-kind-defs";

export interface PersonLastWorkProps {
	lastWork: ActivityLastWork;
}

/**
 * The cell is two lines for every person, so the rows of a people table have one height: the work
 * on one line, then its place and the time. Missing work keeps its timestamp. The cell has no
 * fixed width: its column takes what a tight table leaves, and a long title never widens the table.
 */
export function PersonLastWork({ lastWork: { work, occurredAt } }: PersonLastWorkProps) {
	return (
		<div className="grid max-w-72 min-w-44 grid-cols-[minmax(0,1fr)] gap-0.5 @max-4xl/people:max-w-none @max-4xl/people:min-w-0 @5xl/people:max-w-96">
			{work ? (
				// A long title ends in an ellipsis. The padding keeps the link's focus ring inside the clip.
				<div className="-m-1 truncate p-1">
					<WorkReference item={work} />
				</div>
			) : (
				<span className="truncate text-muted-foreground">{goneWork([])}</span>
			)}
			<p className="flex min-w-0 items-center gap-1.5 text-xs text-muted-foreground">
				{work && (
					<>
						<span className="min-w-0 truncate">
							<ItemReference to={work.repository.reference} level="named" interactive={false} />
						</span>
						<span aria-hidden>·</span>
					</>
				)}
				<span className="shrink-0">
					<RelativeTime value={occurredAt} />
				</span>
			</p>
		</div>
	);
}
