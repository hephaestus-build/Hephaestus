import { type ReactNode, useState } from "react";
import {
	REVIEW_CALL_KIND_LABELS,
	REVIEW_CALL_MODEL_LABELS,
	REVIEW_CALL_STATE_DEFS,
	WAITING_CALL,
} from "@/areas/reviews/vocabulary/review-call-defs";
import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { asDate, durationBetween } from "@/lib/dates";
import { countOf } from "./lineage-chain";
import type { Call } from "./review-call-types";
import { callTree } from "./review-calls";
import { ReviewCallDetail } from "./ReviewCallDetail";
import { WorkflowFacts } from "./WorkflowFacts";

const CALLS_OPEN = 10;
export interface ReviewCallListProps {
	calls: readonly Call[];
	/** Omit to show only the summary of each call. */
	detail?: {
		selected?: string;
		onSelect: (id: string | undefined) => void;
		renderRelated?: (id: string) => ReactNode;
	};
}
type Detail = ReviewCallListProps["detail"];

export function ReviewCallList({ calls, detail }: ReviewCallListProps) {
	if (calls.length === 0) {
		return <p className="text-muted-foreground">No calls were recorded.</p>;
	}
	return (
		<ol aria-label="Review calls" className="min-w-0 space-y-3 text-sm">
			{callTree(calls).map(({ call, phases }) => (
				<li key={call.id} className="space-y-1">
					<CallRow call={call} detail={detail} />
					{[...phases].map(([phase, agents]) => (
						<AgentGroup
							key={JSON.stringify([phase])}
							phase={phase}
							calls={agents}
							detail={detail}
						/>
					))}
				</li>
			))}
		</ol>
	);
}

function AgentGroup({ calls, phase, detail }: ReviewCallListProps & { phase?: string }) {
	const [all, setAll] = useState(false);
	const rest = calls.slice(CALLS_OPEN).filter((call) => call.id !== detail?.selected);
	const failed = rest.filter((call) => call.status === "FAILED").length;
	const more = `Show ${countOf(rest.length, "more call", "more calls")}`;
	return (
		<div className="space-y-2 border-l pt-2 pl-4">
			{phase !== undefined && <p className="font-medium">{phase}</p>}
			<ol aria-label={phase ?? "Agent calls"} className="space-y-3">
				{calls.map((call, index) =>
					all || index < CALLS_OPEN || detail?.selected === call.id ? (
						<li key={call.id}>
							<CallRow call={call} detail={detail} />
						</li>
					) : null,
				)}
			</ol>
			{rest.length > 0 && (
				<Button variant="link" size="inline" onClick={() => setAll(!all)}>
					{all ? "Show fewer calls" : more + (failed > 0 ? `, ${failed} failed` : "")}
				</Button>
			)}
		</div>
	);
}

function CallRow({ call, detail }: { call: Call; detail: Detail }) {
	const { asked, kind, status, startedAt, model } = call;
	const workflow = "workflow" in asked ? asked : undefined;
	const title = call.label ?? workflow?.workflow ?? REVIEW_CALL_KIND_LABELS[kind];
	const badge =
		status === "RUNNING" && startedAt === undefined
			? WAITING_CALL
			: definitionFor(REVIEW_CALL_STATE_DEFS, status);
	return (
		<>
			<div className="flex flex-wrap items-center gap-x-2 gap-y-1 wrap-anywhere">
				<span className="min-w-0 font-medium">{title}</span>
				<StatusBadge def={badge} />
				{title !== REVIEW_CALL_KIND_LABELS[kind] && (
					<span className="text-muted-foreground">{REVIEW_CALL_KIND_LABELS[kind]}</span>
				)}
				{model && (
					<span className="text-muted-foreground">
						{REVIEW_CALL_MODEL_LABELS[model]}
						{call.effort !== undefined && <> · {call.effort} effort</>}
					</span>
				)}
				<CallTimes {...call} />
			</div>
			{workflow && (
				<p className="wrap-anywhere">
					{[workflow.practices.join(", "), workflow.people.join(", ")].filter(Boolean).join(" · ")}
				</p>
			)}
			{call.facts && <WorkflowFacts facts={call.facts} />}
			{call.failure && <p className="wrap-anywhere">{call.failure.message}</p>}
			{detail && (
				<Collapsible
					open={detail.selected === call.id}
					onOpenChange={(open) => detail.onSelect(open ? call.id : undefined)}
				>
					<CollapsibleSummary aria-label={`Call details for ${title}`}>
						Call details
					</CollapsibleSummary>
					<CollapsibleContent>
						{detail.selected === call.id && (
							<>
								<ReviewCallDetail call={call} />
								{detail.renderRelated?.(call.id)}
							</>
						)}
					</CollapsibleContent>
				</Collapsible>
			)}
		</>
	);
}
function CallTimes({
	askedAt,
	startedAt,
	endedAt,
}: Pick<Call, "askedAt" | "startedAt" | "endedAt">) {
	const asked = asDate(askedAt);
	const started = asDate(startedAt);
	const ended = asDate(endedAt);
	const waitEndedAt = started ?? ended;
	return (
		<>
			<span className="text-muted-foreground tabular-nums">
				Asked <ReviewDayTime at={asked} />
			</span>
			{asked !== undefined && waitEndedAt !== undefined && (
				<span className="text-muted-foreground tabular-nums">
					Waited {durationBetween(asked, waitEndedAt)}
				</span>
			)}
			{started !== undefined && (
				<span className="text-muted-foreground tabular-nums">
					Started <ReviewDayTime at={started} />
				</span>
			)}
			{started !== undefined && ended !== undefined && (
				<span className="text-muted-foreground tabular-nums">
					Ran for {durationBetween(started, ended)}
				</span>
			)}
		</>
	);
}
