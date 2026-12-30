import type { ActivityWork } from "@/api/types.gen";
import { SectionLabel } from "@/components/patterns/page/SectionLabel";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";
import { periodLabel, type ActivityPeriod } from "./activity/activity-period";
import { toolOptions } from "./activity/ActivityToolFilter";
import { personWorkGroups } from "./person-work";
import { WorkList, type WorkListProps } from "./WorkList";

export interface PersonWorkProps extends Pick<
	WorkListProps,
	"itemLink" | "placeLink" | "personLink"
> {
	period: ActivityPeriod;
	state: PanelState<{ items: readonly ActivityWork[]; asOf: Date }>;
	more?: MorePages;
}

/** See what a person worked on in the selected period, grouped by source. Each source shows the work that is still open first. */
export function PersonWork({ period, state, more, ...links }: PersonWorkProps) {
	if (state.status !== "ready") {
		return <WorkList state={state} />;
	}
	const groups = personWorkGroups(state.items, state.asOf);
	const sources = toolOptions(groups.map((group) => group.origin));
	const unavailable =
		state.items.length >
		groups.reduce((sum, group) => sum + group.open.content.length + group.recent.content.length, 0);
	return (
		<section data-agent-hidden aria-label="Work" className="min-w-0 space-y-4">
			<h3 className="font-semibold">
				Work{" "}
				<span className="text-sm font-normal text-muted-foreground">· {periodLabel(period)}</span>
			</h3>
			{more?.refreshFailure && (
				<QueryErrorAlert title="We could not refresh work" {...more.refreshFailure} />
			)}
			{groups.map(({ origin, open, recent }) => {
				const source = sources.find((choice) => choice.value === origin.sourceKey);
				return (
					<section key={origin.sourceKey} className="min-w-0 space-y-2">
						{source && (
							<h4>
								<SourceLabel source={source.source} />
							</h4>
						)}
						{open.content.length > 0 && (
							<>
								<SectionLabel as="span" className="block">
									Still open
								</SectionLabel>
								<WorkList state={{ status: "ready", page: open }} {...links} />
							</>
						)}
						{recent.content.length > 0 && (
							<>
								<SectionLabel as="span" className="block">
									{period.kind === "custom" ? "Work in this period" : "Recent work"}
								</SectionLabel>
								<WorkList state={{ status: "ready", page: recent }} {...links} />
							</>
						)}
					</section>
				);
			})}
			{state.items.length === 0 && more?.hasMore !== true && (
				<WorkList state={{ status: "ready", page: { content: [], asOf: state.asOf } }} />
			)}
			{unavailable && <p className="text-sm text-muted-foreground">Some work is unavailable.</p>}
			{more && <LoadMore {...more} items="more work" loadOnPress />}
		</section>
	);
}
