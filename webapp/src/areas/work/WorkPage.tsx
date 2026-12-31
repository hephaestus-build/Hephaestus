import type { ReactNode } from "react";

import type { ActivityPeriod } from "@/areas/work/activity/activity-period";
import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { WorkFrame, type WorkFrameProps } from "@/integrations/levels/WorkFrame";

import { WorkToolFilter, type WorkToolFilterProps } from "./WorkToolFilter";

export interface WorkPageProps extends Pick<WorkFrameProps, "title" | "headingId"> {
	tool: WorkToolFilterProps;
	/** The filters of the one chosen tool, after the filter of the tool. */
	filters?: ReactNode;
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	notice?: ReactNode;
	/** What the work adds up to, over the list. */
	insights?: ReactNode;
	list: ReactNode;
}

/**
 * The Work page of every tool and view: one bar with the tool, its own filters and the period,
 * then the insights over the list. The tool and the view decide what stands in the parts.
 */
export function WorkPage({
	title,
	headingId,
	tool,
	filters,
	period,
	onPeriodChange,
	notice,
	insights,
	list,
}: WorkPageProps) {
	return (
		<WorkFrame
			title={title}
			headingId={headingId}
			filters={
				<>
					<WorkToolFilter {...tool} />
					{filters}
				</>
			}
			period={
				<ActivityPeriodPicker period={period} onPeriodChange={onPeriodChange} updating={false} />
			}
			summary={notice}
		>
			<div className="space-y-8">
				{insights}
				{list}
			</div>
		</WorkFrame>
	);
}
