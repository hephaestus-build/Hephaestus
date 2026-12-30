import { FlowStages } from "@/components/patterns/metrics/FlowStages";
import { Spark } from "@/components/patterns/metrics/Spark";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";

import type { OverviewFlow, OverviewLinks } from "./work-overview";

export interface OverviewFlowsProps extends Pick<OverviewLinks, "listLink"> {
	flows: readonly OverviewFlow[];
	/** The period before, as a comparison ends: "the 7 days before". */
	previous: string;
}

/**
 * How work moves and where it is stuck, one chain for each kind of work of each tool, in that
 * tool's words. Two chains are never added up: a merge request and a pull request pass different
 * stages in different tools.
 */
export function OverviewFlows({ flows, previous, listLink }: OverviewFlowsProps) {
	return (
		<ul className="space-y-6">
			{flows.map((flow) => (
				<li key={flow.key}>
					<Flow flow={flow} previous={previous} listLink={listLink} named={flows.length > 1} />
				</li>
			))}
		</ul>
	);
}

function Flow({
	flow,
	previous,
	listLink,
	named,
}: { flow: OverviewFlow; named: boolean } & Omit<OverviewFlowsProps, "flows">) {
	const Icon = useWorkGlyph(flow.kind, flow.provider);
	const tool = byProvider.get(flow.provider)?.name ?? flow.provider;
	const link = (query: string | undefined) => (query === undefined ? undefined : listLink?.(query));
	let total = 0;
	for (const week of flow.trend?.weeks ?? []) {
		total += week;
	}
	return (
		<div className="space-y-2">
			{(named || flow.trend !== undefined) && (
				<div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-1">
					<p className="flex items-center gap-1.5 text-sm font-medium">
						<Icon aria-hidden className="size-4 shrink-0" />
						{flow.title}
						<span className="sr-only"> on {tool}</span>
					</p>
					{flow.trend !== undefined && (
						<p className="flex items-center gap-2 text-xs text-muted-foreground">
							{flow.trend.label}
							<span className="font-medium text-foreground tabular-nums">
								{formatNumber(total)}
							</span>
							<Spark
								values={flow.trend.weeks}
								label={`Busiest week ${formatNumber(Math.max(0, ...flow.trend.weeks))}, this week ${formatNumber(flow.trend.weeks.at(-1) ?? 0)}`}
								lastOpen
							/>
						</p>
					)}
				</div>
			)}
			<FlowStages
				label={`How ${flow.noun.many} move from opened to merged`}
				noun={flow.noun}
				stages={flow.stages}
				steps={flow.steps}
				previous={previous}
				stageLink={(stage) => link(flow.stages.find(({ key }) => key === stage.key)?.query)}
				stepLink={(step) => link(flow.steps.find(({ key }) => key === step.key)?.query)}
				waitingLink={(step) => link(flow.steps.find(({ key }) => key === step.key)?.waitingQuery)}
			/>
		</div>
	);
}
