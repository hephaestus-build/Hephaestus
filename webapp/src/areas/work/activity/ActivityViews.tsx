import { type ReactNode, useId } from "react";

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { periodLabel, type ActivityPeriod } from "./activity-period";
import type { WorkSearch } from "./activity-search";
import { ActivityPeriodPicker, type ActivityPeriodPickerProps } from "./ActivityPeriodPicker";
import { ActivityWorkLog, type ActivityWorkLogState, type WorkLogSubject } from "./ActivityWorkLog";
import { workLogCopy } from "./PersonActivitySections";

interface ActivityViewsProps<View extends WorkSearch["list"]> extends ActivityPeriodPickerProps {
	view: View;
	onViewChange: (view: View) => void;
	itemsOnly: boolean;
	subject: WorkLogSubject;
	timeline: ActivityWorkLogState;
	filters: ReactNode;
	children: ReactNode;
}

export function ActivityViews<View extends WorkSearch["list"]>({
	view,
	onViewChange,
	itemsOnly,
	subject,
	timeline,
	filters,
	children,
	...range
}: ActivityViewsProps<View>) {
	const personal = subject.people !== "several";
	const items = (
		<ActivityPeriodSection period={range.period}>
			<ActivityWorkLog state={timeline} subject={subject} />
		</ActivityPeriodSection>
	);
	return (
		<Tabs<View>
			value={view}
			onValueChange={(next) => {
				if (next !== null) {
					onViewChange(next);
				}
			}}
		>
			<div className="@container/activity flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
				<div className="flex min-w-0 flex-wrap items-center gap-2 empty:hidden">
					<ActivityTabs personal={personal} itemsOnly={itemsOnly} />
					{filters}
				</div>
				{view !== "open" && (
					<div className="flex min-w-0 flex-wrap items-center gap-2">
						<ActivityPeriodPicker {...range} />
						{view === "timeline" && workLogCopy(timeline)}
					</div>
				)}
			</div>
			<TabsContent value="timeline">{items}</TabsContent>
			{children}
		</Tabs>
	);
}

export function ActivityPeriodSection({
	period,
	children,
}: {
	period: ActivityPeriod;
	children: ReactNode;
}) {
	const id = useId();
	return (
		<section aria-labelledby={id}>
			<h2 id={id} className="sr-only">
				{periodLabel(period)}
			</h2>
			{children}
		</section>
	);
}

export function ActivityTabs({
	personal = false,
	itemsOnly = false,
}: {
	personal?: boolean;
	itemsOnly?: boolean;
}) {
	return (
		<TabsList aria-label={personal ? "Your work" : "Work of the workspace"}>
			{!itemsOnly && !personal && <TabsTrigger value="people">People</TabsTrigger>}
			<TabsTrigger value="timeline">{personal ? "By item" : "Items"}</TabsTrigger>
			<TabsTrigger value="trends">Trends</TabsTrigger>
			{!itemsOnly && personal && <TabsTrigger value="open">Open work</TabsTrigger>}
		</TabsList>
	);
}
