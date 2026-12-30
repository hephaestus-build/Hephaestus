import type { ActivityLastWork } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { WorkRowContent } from "./WorkRowContent";

import { goneWork } from "./activity-kind-defs";

export interface PersonLastWorkProps {
	lastWork: ActivityLastWork;
}

/** Missing work keeps its timestamp. The pinned name shares the phone width with this cell. */
export function PersonLastWork({ lastWork: { work, occurredAt } }: PersonLastWorkProps) {
	const when = <RelativeTime value={occurredAt} />;
	return (
		<div className="@container/last-work grid w-[calc(100vw-14.5rem)] min-w-0 gap-1 whitespace-normal sm:w-72">
			{work ? (
				<WorkRowContent reference={work.reference} captions={[when]} />
			) : (
				<>
					<span className="text-muted-foreground">{goneWork([])}</span>
					<span className="text-xs text-muted-foreground">{when}</span>
				</>
			)}
		</div>
	);
}
