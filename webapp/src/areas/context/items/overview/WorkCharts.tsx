import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";

import type { OverviewLinks, WorkOverviewData } from "./work-overview";
import { type OverviewCharts, WorkOverview } from "./WorkOverview";

export interface WorkChartsProps extends OverviewLinks {
	overview: WorkOverviewData;
	charts?: OverviewCharts;
	/** A read of the charts failed. Its charts are missing, which is not the same as nothing there. */
	failure?: ReadRetry & { error: unknown };
}

/** The charts of Work that the reads gave, and that some are missing where a read failed. */
export function WorkCharts({ overview, charts, failure, ...links }: WorkChartsProps) {
	return (
		<div className="space-y-3 empty:hidden">
			{failure && <QueryErrorAlert title="We could not load all charts" {...failure} />}
			<WorkOverview state={{ status: "ready", overview }} charts={charts} {...links} />
		</div>
	);
}
