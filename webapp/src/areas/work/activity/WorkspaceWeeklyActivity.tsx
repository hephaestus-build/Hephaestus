import type { ComponentProps, ReactElement } from "react";

import { useActivityWork, type ActivityScope } from "@/areas/work/hooks/use-activity";
import { useWorkspaceSummary } from "@/areas/work/hooks/use-workspace-summary";
import { utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { projectActivityLabel, type ProviderType } from "@/lib/provider/provider-terms";

import { selectedActivityWeek } from "./activity-buckets";
import { ActivityWeeklySummary, type ActivityWeekPicker } from "./ActivityWeeklySummary";
import { ActivityWorkLog } from "./ActivityWorkLog";

export function WorkspaceWeeklyActivity({
	scope,
	providerType,
	week,
	personLink,
	categoryLink,
	periodPicker,
}: {
	scope: ActivityScope;
	providerType: ProviderType;
	week: ActivityWeekPicker;
	personLink: (person: { id: number | string }) => ReactElement;
	categoryLink: ComponentProps<typeof ActivityWeeklySummary>["categoryLink"];
	periodPicker?: ReactElement;
}) {
	const summary = useWorkspaceSummary(scope, true);
	const selection = selectedActivityWeek(summary, week.day);
	const log = useActivityWork(
		{
			...scope,
			workspace: true,
			enabled: selection !== undefined,
			copy: { title: "Work", providerType, people: true },
		},
		selection?.span,
	);
	if (
		summary.status === "ready" &&
		Object.values(summary.overview.tally).every((count) => count === 0)
	) {
		return periodPicker === undefined ? null : (
			<Section size="lg" title={projectActivityLabel(providerType)} actions={periodPicker}>
				<p className="text-sm text-muted-foreground">
					No {projectActivityLabel(providerType).toLowerCase()} in this range.
				</p>
			</Section>
		);
	}
	return (
		<>
			<Section
				size="lg"
				title={`${projectActivityLabel(providerType)} by week`}
				actions={periodPicker}
			>
				<ActivityWeeklySummary
					state={summary}
					week={week}
					providerType={providerType}
					categoryLink={categoryLink}
				/>
			</Section>
			{selection && (
				<Section
					size="lg"
					title={`Work for ${utcBucketLabel(selection.start, "WEEK", selection.span)}`}
					actions={
						<Button size="sm" variant="outline" onClick={() => week.onChange(undefined)}>
							Clear week
						</Button>
					}
				>
					<ActivityWorkLog
						state={log}
						providerType={providerType}
						personLink={personLink}
						subject={{ people: "several" }}
					/>
				</Section>
			)}
		</>
	);
}
