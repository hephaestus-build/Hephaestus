import { millisecondsInDay } from "date-fns/constants";
import type { ReactNode } from "react";
import type {
	ProviderReference,
	SourceActivitySummary,
	SourceActivityCount,
} from "@/api/types.gen";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { StatTile } from "@/components/patterns/metrics/StatTile";
import { deltaPhrase } from "@/components/patterns/metrics/time-buckets";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { useArtwork } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { capitalise } from "@/lib/text";
import { dayStarts } from "./activity-action-chart";
import { ActivityProvider, ActivityDetailSource } from "./activity-grammar";
import { previousPeriod, type ActivityPeriod } from "./activity-period";
import { activitySources } from "./activity-source";
import { weekStarts } from "./activity-tally";
import { toolOptions } from "./ActivityToolFilter";

export type GroupState<T> = PanelState<{ groups: readonly T[] }>;
export type SummaryState = PanelState<{ summary: SourceActivitySummary }>;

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
							<ActivityDetailSource value={sourceKey}>
								<Section title={<SourceLabel source={choice.source} />}>
									{children(group, choice.label)}
								</Section>
							</ActivityDetailSource>
						</ActivityProvider>
					)
				);
			})}
		</div>
	);
}

export function NativeTrends({ state, period }: { state: SummaryState; period: ActivityPeriod }) {
	if (state.status !== "ready") {
		return <PendingGroups state={state} />;
	}
	const { current, previous } = state.summary;
	const origins = new Map(
		[...current.counts, ...(previous?.counts ?? [])].map(({ origin }) => [
			origin.sourceKey,
			origin,
		]),
	);
	if (origins.size === 0) {
		return (
			<p className="text-sm text-muted-foreground">No activity from other tools in this period.</p>
		);
	}
	return (
		<div className="mt-8 grid min-w-0 gap-4 sm:grid-cols-2 lg:grid-cols-3">
			{toolOptions([...origins.values()]).map(({ source, value }) => {
				const here = current.counts.filter((row) => row.origin.sourceKey === value);
				const before = previous?.counts.filter((row) => row.origin.sourceKey === value);
				const kinds = new Set([...here, ...(before ?? [])].map((row) => row.kind));
				return [...kinds].map((kind) => (
					<ActionTile
						key={JSON.stringify([value, kind])}
						source={source}
						kind={kind}
						period={period}
						span={current}
						counts={here.filter((row) => row.kind === kind)}
						previous={before?.filter((row) => row.kind === kind)}
					/>
				));
			})}
		</div>
	);
}

function ActionTile({
	source,
	kind,
	period,
	span,
	counts,
	previous,
}: {
	source: ReturnType<typeof toolOptions>[number]["source"];
	kind: string;
	period: ActivityPeriod;
	span: SourceActivitySummary["current"];
	counts: SourceActivityCount[];
	previous?: SourceActivityCount[];
}) {
	const artwork = useArtwork(source.provider);
	const action = artwork?.activity?.(kind);
	if (!action) {
		return null;
	}
	const daily = span.to.getTime() - span.from.getTime() <= 31 * millisecondsInDay;
	const starts = daily ? dayStarts(span) : weekStarts(span.from, span.to);
	const byDay = new Map(counts.map(({ day, count }) => [day.getTime(), count]));
	const rows = starts.map((start) => {
		let count = 0;
		for (let day = 0; day < (daily ? 1 : 7); day += 1) {
			count += byDay.get(start.getTime() + day * millisecondsInDay) ?? 0;
		}
		return { start: start.getTime(), count };
	});
	const total = counts.reduce((sum, row) => sum + row.count, 0);
	const before = previousPeriod(period, span);
	const delta =
		before &&
		previous &&
		deltaPhrase(
			total,
			previous.reduce((sum, row) => sum + row.count, 0),
			before.name,
		);
	const name = capitalise(action.noun.many);
	return (
		<StatTile
			title={name}
			icon={<action.icon size={16} />}
			value={formatNumber(total)}
			detail={
				<div className="flex flex-wrap gap-2 text-xs text-muted-foreground">
					<SourceLabel source={source} />
					{delta}
				</div>
			}
		>
			<BucketBars
				name={name}
				span={span}
				bucket={daily ? "DAY" : "WEEK"}
				fill="var(--chart-1)"
				rows={rows}
			/>
		</StatTile>
	);
}
