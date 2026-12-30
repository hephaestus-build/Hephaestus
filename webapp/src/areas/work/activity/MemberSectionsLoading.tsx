import { STAT_TILE_GRID, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { Section } from "@/components/patterns/page/Section";
import { Skeleton } from "@/components/ui/skeleton";

import { type ActivityPeriod, periodLabel } from "./activity-period";
import { ACTIVITY_CATEGORIES } from "./activity-search";
import { WorkLogLoading } from "./WorkLogLoading";

export interface MemberSectionsLoadingProps {
	level: 2 | 3;
	period: ActivityPeriod;
}

/** The sections of a member while their code loads: the counts of the period and the timeline. */
export function MemberSectionsLoading({ level, period }: MemberSectionsLoadingProps) {
	return (
		<>
			<Section level={level} size="lg" title={periodLabel(period)}>
				<div aria-hidden className="@container">
					<div className={STAT_TILE_GRID}>
						{ACTIVITY_CATEGORIES.map((category) => (
							<ActivityTileSkeleton key={category} />
						))}
					</div>
				</div>
			</Section>
			<Section level={level} size="lg" title="Timeline">
				<WorkLogLoading />
			</Section>
		</>
	);
}

/** A tile's shape while the summary loads: the title, the number, the bars and a chip. */
export function ActivityTileSkeleton() {
	return (
		<StatTileSkeleton>
			<Skeleton className="h-16 w-full" />
			<Skeleton className="h-4 w-20" />
		</StatTileSkeleton>
	);
}
