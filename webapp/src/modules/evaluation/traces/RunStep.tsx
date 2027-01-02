import { useState } from "react";
import type { RunDetail, RunEvent, RunUnread } from "@/api/types.gen";
import { Select, SelectTrigger, SelectValue, SelectContent } from "@/components/ui/select";
import { refusalReason, runReason, runState } from "@/domain/reviews/run-state";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { hasText } from "@/lib/text";
import { blockedBy } from "@/modules/evaluation/traces/run-evidence";
import { StepRecord } from "@/modules/evaluation/traces/StepRecord";
import {
	findStep,
	namedStep,
	type RunNode,
} from "@/modules/reviews/workflows/shared/workflow-graph";

function round(event: RunEvent) {
	const number = Number(event.path.at(-1));
	return event.node !== undefined &&
		event.path.at(-2) === event.node &&
		Number.isSafeInteger(number) &&
		number > 1
		? `Round ${number}`
		: undefined;
}
export function useStepRecords(events: RunEvent[], nodes: RunNode[] = [], hasResult = false) {
	const [record, choose] = useState<string>();
	const records = events.flatMap((item) =>
		item.detailId === undefined
			? []
			: [
					{
						value: item.detailId,
						label: detailLabel(item, nodes),
					},
				],
	);
	for (const label of new Set(records.map((item) => item.label))) {
		const matches = records.filter((r) => r.label === label);
		if (matches.length > 1) {
			for (const [i, item] of matches.entries()) {
				item.label = `${label} ${i + 1} of ${matches.length}`;
			}
		}
	}
	const id = records.find((item) => item.value === record)?.value ?? firstRecord(events, hasResult);
	if (id !== record) {
		choose(id);
	}
	return { id, records, choose };
}
/** Open what decided the check: its failure if it has no result, then its answer, then its last read. */
function firstRecord(events: RunEvent[], hasResult: boolean) {
	const recorded = events.filter((event) => event.detailId !== undefined).reverse();
	const failure = hasResult ? undefined : recorded.find((event) => event.state === "failed");
	return (
		failure ??
		recorded.find((event) => event.operation === "agent") ??
		recorded.find((event) => event.operation !== "log") ??
		recorded[0]
	)?.detailId;
}
function detailLabel(item: RunEvent, nodes: RunNode[]) {
	if (item.operation === "log") {
		return item.node === "excluded" ? "Files left out" : "Note";
	}
	const part = item.path.at(-3);
	if (item.node === "checkPart" && item.operation === "agent" && part !== undefined) {
		return `Part ${part}`;
	}
	const step = item.node === undefined ? undefined : findStep(nodes, item.node);
	const name = step && namedStep(step);
	if (name !== undefined) {
		return name;
	}
	if (item.node === "source" && item.operation === "read") {
		return "Read sources";
	}
	return item.operation === "read" ? "Read" : "Answer";
}
interface Props {
	events: RunEvent[];
	selection: ReturnType<typeof useStepRecords>;
	loading: boolean;
	detail?: RunDetail;
	practice?: boolean;
	title?: string;
}
const ends = new Map([
	["usable", "Response received"],
	["uncertain", "Response unconfirmed"],
	["refused", "Refused"],
	["failed", "Failed"],
]);
const unreadReasons = {
	NO_ACCESS: "Hephaestus has no access to it.",
	NOT_FOUND: "It does not exist, or Hephaestus cannot see it.",
	PROVIDER_ERROR: "Its tool did not give it to us.",
	REPOSITORIES_NOT_STORED: "This server keeps no copies of repositories.",
} satisfies Record<RunUnread["reason"], string>;
export function RunStep({ events, selection, loading, detail, practice, title }: Props) {
	const { id, records, choose } = selection;
	const lastRecord = [...events].reverse().find((event) => event.detailId !== undefined)?.detailId;
	const cause = !loading && detail ? blockedBy(detail, id === lastRecord) : undefined;
	const failure =
		id !== undefined && !loading && detail?.state === "available" ? detail.failure : undefined;
	// An absent list also stands for a read that recorded no reasons, so it never says that everything was read.
	const unread =
		id !== undefined && !loading && detail?.state === "available" ? (detail.unread ?? []) : [];
	return (
		<section data-agent-hidden="" className="space-y-3">
			<h2 className="font-semibold">{title ?? "Step details"}</h2>
			{records.length > 1 && (
				<Select items={records} value={id} onValueChange={(value) => choose(value ?? undefined)}>
					<SelectTrigger aria-label="Recorded details">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Recorded details" />
				</Select>
			)}
			{events.some(
				(event) =>
					event.operation === "agent" && event.state === "finished" && event.detailId === undefined,
			) && <p>The full record of an answer was not kept.</p>}
			{id !== undefined && loading && <p role="status">Loading details…</p>}
			{cause && <p>{cause}</p>}
			{failure && (
				<section className="space-y-2 wrap-anywhere">
					<h3 className="font-semibold">Rejected answer</h3>
					<p>{refusalReason(failure.reason)}</p>
					{failure.field !== undefined && (
						<p>
							Field · <code>{failure.field}</code>
						</p>
					)}
					{failure.answer !== undefined && (
						<pre className="whitespace-pre-wrap">{failure.answer}</pre>
					)}
				</section>
			)}
			{id !== undefined &&
				!loading &&
				(detail?.state === "available" && detail.value !== undefined ? (
					<StepRecord value={detail.value} />
				) : (
					<p>{unavailableText(detail?.state, "The details are unavailable.")}</p>
				))}
			{unread.length > 0 && (
				<section className="space-y-2 wrap-anywhere">
					<h3 className="font-semibold">Linked work that we could not read</h3>
					<ul className="space-y-1">
						{unread.map(({ reference, reason }) => (
							<li key={reference}>
								{reference} · {unreadReasons[reason]}
							</li>
						))}
					</ul>
				</section>
			)}
			{events
				.filter((event) => practice !== true || event.attempts.length > 0)
				.map((event) => (
					<div key={event.position}>
						{practice === true && events.length > 1 && (
							<>{records.find((item) => item.value === event.detailId)?.label ?? "Answer"} · </>
						)}
						{[
							round(event),
							runState(event.state ?? ""),
							practice !== true && !failure ? runReason(event.reason) : undefined,
							event.at?.toLocaleTimeString(),
						]
							.filter(hasText)
							.join(" · ")}
						{event.attempts.map((call, index) => (
							<p key={call.id}>
								{event.attempts.length > 1 && `Answer ${index + 1} of ${event.attempts.length} · `}
								{call.model ?? "Model unavailable"} ·{" "}
								{ends.get(call.end ?? "") ?? (call.endedAt === undefined ? "In progress" : "Ended")}{" "}
								· {call.costUsd === undefined ? "Price unavailable" : formatCostUsd(call.costUsd)} ·{" "}
								{(call.inputTokens + call.outputTokens).toLocaleString()} tokens
								{call.endedAt !== undefined && (
									<>
										{" "}
										·{" "}
										{durationText(
											(call.endedAt.getTime() - (call.dispatchedAt ?? call.startedAt).getTime()) /
												1000,
										)}
									</>
								)}
							</p>
						))}
					</div>
				))}
		</section>
	);
}

export function unavailableText(state: string | undefined, fallback: string) {
	if (state === "expired") {
		return "The evidence expired.";
	}
	if (state === "deleted") {
		return "The evidence was removed.";
	}
	return fallback;
}
