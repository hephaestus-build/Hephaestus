import type { ActivityLastWork } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { WorkRowContent } from "./WorkRowContent";

import { goneWork } from "./activity-kind-defs";

export interface PersonLastWorkProps {
	lastWork: ActivityLastWork;
}

/** Missing work keeps its timestamp. */
export function PersonLastWork({ lastWork: { work, occurredAt } }: PersonLastWorkProps) {
	const when = <RelativeTime value={occurredAt} />;
	return (
		<div className="@container/last-work grid w-72 max-w-full min-w-0 gap-1 whitespace-normal @max-4xl/people:w-full">
			{work ? (
				<WorkRowContent work={work} captions={[when]} />
			) : (
				<>
					<span className="text-muted-foreground">{goneWork([])}</span>
					<span className="text-xs text-muted-foreground">{when}</span>
				</>
			)}
		</div>
	);
}
