import { type ReactNode, useState } from "react";
import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { asDate } from "@/lib/dates";
import { countOf } from "./lineage-chain";
import {
	REVIEW_CALL_KIND_LABELS,
	REVIEW_CALL_MODEL_LABELS,
	REVIEW_CALL_STATE_DEFS,
	WAITING_CALL,
} from "./review-call-defs";
import type { Call, CallNames } from "./review-call-types";
import { callTree, type CallNode, personName, practiceName } from "./review-calls";
import { reviewDuration } from "./review-steps";
import { ReviewCallDetail } from "./ReviewCallDetail";
import { WorkflowFacts } from "./WorkflowFacts";

const CALLS_OPEN = 10;
export interface ReviewCallListProps {
	calls: readonly Call[];
	names?: CallNames;
	/** Omit to show only the summary of each call. */
	detail?: {
		selected?: string;
		onSelect: (id: string | undefined) => void;
		renderRelated?: (id: string) => ReactNode;
	};
}
type Options = Omit<ReviewCallListProps, "calls">;

export function ReviewCallList({ calls, ...options }: ReviewCallListProps) {
	if (calls.length === 0) {
		return <p className="text-muted-foreground">No calls were recorded.</p>;
	}
	return (
		<ol aria-label="Review calls" className="min-w-0 space-y-3 text-sm">
			{callTree(calls).map((node) => (
				<Branch key={node.call.id} node={node} {...options} />
			))}
		</ol>
	);
}

function Branch({ node: { call, phases }, ...options }: Options & { node: CallNode }) {
	return (
		<li className="space-y-1">
			<CallRow call={call} {...options} />
			{[...phases].map(([phase, nodes]) => (
				<CallGroup key={JSON.stringify([phase])} phase={phase} nodes={nodes} {...options} />
			))}
		</li>
	);
}

function containsCall(node: CallNode, id: string): boolean {
	return (
		node.call.id === id ||
		[...node.phases.values()].some((group) => group.some((child) => containsCall(child, id)))
	);
}

function CallGroup({ nodes, phase, ...options }: Options & { nodes: CallNode[]; phase?: string }) {
	const [all, setAll] = useState(false);
	const selected = options.detail?.selected;
	const tail = nodes.slice(CALLS_OPEN);
	const current =
		selected === undefined ? undefined : tail.find((node) => containsCall(node, selected));
	const rest = tail.filter((node) => node !== current);
	const visible = all ? nodes : nodes.slice(0, CALLS_OPEN);
	if (!all && current) {
		visible.push(current);
	}
	const failed = rest.filter(({ call }) => call.status === "FAILED").length;
	const more = `Show ${countOf(rest.length, "more call", "more calls")}`;
	return (
		<div className="space-y-2 border-l pt-2 pl-4">
			{phase !== undefined && <p className="font-medium">{phase}</p>}
			<ol aria-label={phase ?? "Calls"} className="space-y-3">
				{visible.map((node) => (
					<Branch key={node.call.id} node={node} {...options} />
				))}
			</ol>
			{rest.length > 0 && (
				<Button variant="link" size="inline" onClick={() => setAll(!all)}>
					{all ? "Show fewer calls" : more + (failed > 0 ? `, ${failed} failed` : "")}
				</Button>
			)}
		</div>
	);
}

function CallRow({ call, detail, names }: Options & { call: Call }) {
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
					{[
						workflow.practices.map((key) => practiceName(key, names)).join(", "),
						workflow.people.map((id) => personName(id, names)).join(", "),
					]
						.filter(Boolean)
						.join(" · ")}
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
								<ReviewCallDetail call={call} names={names} />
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
			{waitEndedAt === undefined && (
				<span className="text-muted-foreground tabular-nums">
					Asked <ReviewDayTime at={asked} />
				</span>
			)}
			{asked !== undefined && waitEndedAt !== undefined && (
				<span className="text-muted-foreground tabular-nums">
					Waited {reviewDuration(waitEndedAt.getTime() - asked.getTime())}
				</span>
			)}
			{started !== undefined && ended === undefined && (
				<span className="text-muted-foreground tabular-nums">
					Started <ReviewDayTime at={started} />
				</span>
			)}
			{started !== undefined && ended !== undefined && (
				<span className="text-muted-foreground tabular-nums">
					Ran for {reviewDuration(ended.getTime() - started.getTime())}
				</span>
			)}
		</>
	);
}
