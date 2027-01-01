import { lazy, Suspense, useState } from "react";
import type { ReviewCall, ReviewCallDetail as CallDetail } from "@/api/types.gen";
import {
	REVIEW_CALL_KIND_LABELS,
	REVIEW_CALL_EFFORT_LABELS,
	callContentMessage,
	reviewCallReason,
	REVIEW_CALL_MODEL_LABELS,
	REVIEW_CALL_STATE_DEFS,
	WAITING_CALL,
} from "@/areas/reviews/vocabulary/review-call-defs";
import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { asDate, durationBetween, durationText } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";
import { CallDetailPending } from "./CallDetailPending";
import {
	callTree,
	firstFailedCall,
	longestWait,
	type CallNode,
	type CallNames,
	practiceName,
} from "./review-calls";

// The list says what each call did. What it asked and answered loads when a reader opens it.
const ReviewCallDetail = lazy(async () => {
	const { ReviewCallDetail: Detail } = await import("./ReviewCallDetail");
	return { default: Detail };
});

const CALLS_OPEN = 10;
export interface ReviewCallListProps {
	calls: readonly ReviewCall[];
	names?: CallNames;
	/** Omit to show only the summary of each call. */
	detail?: {
		selected?: string;
		state: PanelState<{ call: CallDetail }>;
		onSelect: (id: string | undefined) => void;
	};
}
type Options = Omit<ReviewCallListProps, "calls">;

export function ReviewCallList({ calls, ...options }: ReviewCallListProps) {
	if (calls.length === 0) {
		return <p className="text-muted-foreground">No calls were recorded.</p>;
	}
	const failure = firstFailedCall(calls);
	const wait = longestWait(calls);
	return (
		<div className="min-w-0 space-y-3 text-sm">
			{(failure !== undefined || wait !== undefined) && (
				<div className="space-y-1 wrap-anywhere">
					{failure !== undefined && (
						<p>
							First failure: <CallName call={failure.call} detail={options.detail} />,{" "}
							<ReviewDayTime at={failure.at} />.
						</p>
					)}
					{wait !== undefined && (
						<p>
							Longest wait: <CallName call={wait.call} detail={options.detail} />,{" "}
							{durationText(wait.seconds)}.
						</p>
					)}
				</div>
			)}
			<CallGroup label="Review calls" nodes={callTree(calls)} {...options} />
		</div>
	);
}

/** The name of a call in a sentence. It opens the call where the list can open one. */
function CallName({ call, detail }: Pick<Options, "detail"> & { call: ReviewCall }) {
	const title = callTitle(call);
	return detail !== undefined && call.contentState === "KEPT" ? (
		<Button variant="link" size="inline" onClick={() => detail.onSelect(call.id)}>
			{title}
		</Button>
	) : (
		<span className="font-medium">{title}</span>
	);
}

function callTitle(call: ReviewCall) {
	return call.label ?? call.phase ?? REVIEW_CALL_KIND_LABELS[call.kind];
}

function containsCall(node: CallNode, id: string): boolean {
	return (
		node.call.id === id ||
		[...node.phases.values()].some((group) => group.some((child) => containsCall(child, id)))
	);
}

function CallGroup({ nodes, label, ...options }: Options & { nodes: CallNode[]; label: string }) {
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
	const failed = rest.filter(({ call }) => call.state === "FAILED").length;
	const more = `Show ${countOf(rest.length, "more call", "more calls")}`;
	return (
		<div className="min-w-0 space-y-3 text-sm">
			<ol aria-label={label} className="space-y-3">
				{visible.map(({ call, phases }) => (
					<li className="space-y-1" key={call.id}>
						<CallRow call={call} {...options} />
						{[...phases].map(([phase, children]) => (
							<div key={JSON.stringify(phase)} className="space-y-2 border-l pt-2 pl-4">
								{phase !== null && <p className="font-medium">{phase}</p>}
								<CallGroup
									label={phase ?? `Calls inside ${callTitle(call)}`}
									nodes={children}
									{...options}
								/>
							</div>
						))}
					</li>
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

function CallRow({ call, detail, names }: Options & { call: ReviewCall }) {
	const { kind, state, startedAt, model } = call;
	const title = callTitle(call);
	const message = callContentMessage(call.contentState);
	const badge =
		state === "RUNNING" && startedAt === null
			? WAITING_CALL
			: definitionFor(REVIEW_CALL_STATE_DEFS, state);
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
						{call.modelName !== null && <> · {call.modelName}</>}
						{call.effort !== null && <> · {REVIEW_CALL_EFFORT_LABELS[call.effort]}</>}
					</span>
				)}
				{call.attempt !== null && call.attempt > 0 && <span>Attempt {call.attempt + 1}</span>}
				<CallTimes askedAt={call.askedAt} startedAt={call.startedAt} endedAt={call.endedAt} />
			</div>
			{call.practiceSlugs.length > 0 && (
				<p className="wrap-anywhere">
					{call.practiceSlugs.map((key) => practiceName(key, names)).join(", ")}
				</p>
			)}
			{call.failureReason !== null && <p>{reviewCallReason(call.failureReason)}</p>}
			{message !== undefined && <p className="text-muted-foreground">{message}</p>}
			{detail && call.contentState === "KEPT" && (
				<Collapsible
					open={detail.selected === call.id}
					onOpenChange={(open) => detail.onSelect(open ? call.id : undefined)}
				>
					<CollapsibleSummary aria-label={`Call details for ${title}`}>
						Call details
					</CollapsibleSummary>
					<CollapsibleContent>
						{detail.selected === call.id && (
							<Suspense fallback={<CallDetailPending />}>
								<ReviewCallDetail state={detail.state} names={names} />
							</Suspense>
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
}: Pick<ReviewCall, "askedAt" | "startedAt" | "endedAt">) {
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
