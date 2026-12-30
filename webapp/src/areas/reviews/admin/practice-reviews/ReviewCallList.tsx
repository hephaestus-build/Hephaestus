import { useState } from "react";
import type { ReviewPractice, ReviewCall, ReviewCallDetail as CallDetail } from "@/api/types.gen";
import {
	REVIEW_CALL_KIND_LABELS,
	REVIEW_CALL_EFFORT_LABELS,
	callContentMessage,
	callFailureText,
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
import { InlineLink } from "@/components/ui/inline-link";
import { asDate, durationBetween } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { countOf } from "./lineage-chain";
import { callAnchor, callTree, type CallNode, type CallNames, practiceName } from "./review-calls";
import { ReviewCallDetail } from "./ReviewCallDetail";
import type { ReviewPracticeListProps } from "./ReviewPracticeList";

const CALLS_OPEN = 10;
export interface ReviewCallListProps {
	calls: readonly ReviewCall[];
	/** Show the target even when it follows the first ten calls or has no details. */
	reveal?: { id: string; onMount: (row: HTMLLIElement | null) => void };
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
	return <CallGroup label="Review calls" nodes={callTree(calls)} {...options} />;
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
	const selected = options.reveal?.id ?? options.detail?.selected;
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
					<li
						className="space-y-1"
						key={call.id}
						tabIndex={-1}
						id={callAnchor(call.id)}
						ref={options.reveal?.id === call.id ? options.reveal.onMount : undefined}
					>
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
						{detail.selected === call.id && <ReviewCallDetail state={detail.state} names={names} />}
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

/** The practice can keep a link after the journal discards the workflow's words. */
export function FailedCallList({
	practice,
	callLinks,
}: {
	practice: ReviewPractice;
	callLinks?: ReviewPracticeListProps["callLinks"];
}) {
	const { failures } = practice;
	if (!failures) {
		return null;
	}
	return (
		<div className="space-y-1 wrap-anywhere">
			{failures.total > failures.steps.length && (
				<p className="text-xs text-muted-foreground">
					Showing the {formatNumber(failures.steps.length)} most recent of{" "}
					{formatNumber(failures.total)} failed calls.
				</p>
			)}
			{failures.steps.map((step, index) => {
				const unavailable = callContentMessage(step.contentState);
				return (
					<p key={step.id}>
						{step.itemCount > 1 && <>{formatNumber(step.itemCount)} items · </>}
						{callFailureText(step)}{" "}
						{unavailable !== undefined && (
							<span className="text-muted-foreground">{unavailable} </span>
						)}
						{callLinks && callLinks.calls.some((call) => call.id === step.id) && (
							<InlineLink
								target="_self"
								href={`#${callAnchor(step.id)}`}
								tone="action"
								onClick={(event) => {
									event.preventDefault();
									callLinks.show(step.id);
								}}
							>
								Show call{failures.steps.length > 1 ? ` ${index + 1}` : ""}
								<span className="sr-only"> for {practice.practiceName}</span>
							</InlineLink>
						)}
					</p>
				);
			})}
		</div>
	);
}
