import type { ReactNode } from "react";
import type { ProviderReference } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";
import { ActivityProvider } from "./activity-grammar";
import { activitySources } from "./activity-source";
import { toolOptions } from "./ActivityToolFilter";

export type GroupState<T> = PanelState<{ groups: readonly T[] }>;

function PendingGroups({ state }: { state: PanelState<never> }) {
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load activity" {...state} />;
	}
	return (
		<LoadingRegion label="Loading activity…">
			<Skeleton className="h-48 w-full" />
		</LoadingRegion>
	);
}
export function ActivityGroups<T extends { source: ProviderReference }>({
	state,
	children,
}: {
	state: GroupState<T>;
	children: (group: T, label: string) => ReactNode;
}) {
	if (state.status !== "ready") {
		return <PendingGroups state={state} />;
	}
	const choices = toolOptions(activitySources(state.groups.map((group) => group.source)));
	if (choices.length === 0) {
		return <p className="text-sm text-muted-foreground">No code activity in this period.</p>;
	}
	return (
		<div className="space-y-8">
			{state.groups.map((group) => {
				if (!isAvailableReference(group.source)) {
					return null;
				}
				const { provider, sourceKey } = group.source.origin;
				const choice = choices.find((item) => item.value === sourceKey);
				return (
					choice && (
						<ActivityProvider value={provider} key={sourceKey}>
							<Section title={<SourceLabel source={choice.source} />}>
								{children(group, choice.label)}
							</Section>
						</ActivityProvider>
					)
				);
			})}
		</div>
	);
}
