import { Link } from "@tanstack/react-router";
import type { RunEvent } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { readCoverage } from "@/modules/evaluation/traces/run-evidence";
import type { RunFeed } from "@/modules/evaluation/traces/run-trace";
import { RunEvidence } from "@/modules/evaluation/traces/RunEvidence";
import { RunStep, useStepRecords } from "@/modules/evaluation/traces/RunStep";
import type {
	Check,
	LiveReviewAddress,
	Selection,
} from "@/modules/reviews/runs/shared/live-review";
import { useRunEvidence, useRunStep } from "@/modules/reviews/runs/use-run-step";
import {
	findStep,
	stepName,
	workflowGraph,
} from "@/modules/reviews/workflows/shared/workflow-graph";

type Address = Pick<LiveReviewAddress, "workspaceSlug" | "reviewId" | "own">;

interface LiveReviewRecordContainerProps extends Address {
	feed: RunFeed;
	/** The open check or step. */
	selected: Selection | undefined;
	/** The run of the open check or step, the target of a check, and the journal events that name its records. */
	current: { run: string; target?: string; events: RunEvent[] };
	check?: Check;
}

/**
 * The stored record of the open check or step. The live page loads this module when the reader opens one, because
 * a review opens without it.
 */
export function LiveReviewRecordContainer({
	workspaceSlug,
	reviewId,
	own,
	feed,
	selected,
	current,
	check,
}: LiveReviewRecordContainerProps) {
	return (
		<>
			{!own && check && current.target !== undefined && (
				<ReadRecord
					key={check.id}
					workspaceSlug={workspaceSlug}
					run={current.run}
					target={current.target}
				/>
			)}
			<StoredRecord
				key={JSON.stringify(selected)}
				workspaceSlug={workspaceSlug}
				reviewId={reviewId}
				own={own}
				feed={feed}
				events={current.events}
				check={check}
				step={selected?.kind === "step" ? selected.id : current.target}
			/>
		</>
	);
}

/** What the open check read and searched. */
function ReadRecord({
	workspaceSlug,
	run,
	target,
}: {
	workspaceSlug: string;
	run: string;
	target: string;
}) {
	const evidence = useRunEvidence(workspaceSlug, run, target);
	if (evidence.status === "loading") {
		return <p role="status">Loading evidence…</p>;
	}
	const detail = evidence.status === "ready" ? evidence.data : undefined;
	return (
		<RunEvidence
			coverage={
				detail?.state === "available" && detail.value !== undefined
					? readCoverage(detail.value, run, target)
					: undefined
			}
		/>
	);
}

/** The stored record of the open check or step: what it read, what it asked and what came back. */
function StoredRecord({
	workspaceSlug,
	reviewId,
	own,
	feed,
	events,
	check,
	step,
}: Address & {
	feed: RunFeed;
	events: RunEvent[];
	check?: Check;
	step?: string;
}) {
	const { run, workflow, version } = feed.summary;
	const selection = useStepRecords(events, feed.graph?.sequence, check?.outcome !== undefined);
	const detail = useRunStep({ workspaceSlug, reviewId, own, run }, selection.id);
	const published = own ? undefined : workflowGraph.safeParse(feed.graph).data;
	const nodeId =
		events.find((event) => event.detailId === selection.id)?.node ?? step?.split("/").at(-1);
	const node = published && nodeId !== undefined ? findStep(published.sequence, nodeId) : undefined;
	return (
		<>
			{!own && workflow !== undefined && version !== undefined && (
				<div className="flex flex-wrap gap-3 text-sm">
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/workflows/$workflow"
								params={{ workspaceSlug, workflow }}
								search={{ version, line: node?.line }}
							/>
						}
					>
						Open workflow{node && <> · {stepName(node)}</>}
					</InlineLink>
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/workflows/$workflow"
								params={{ workspaceSlug, workflow }}
								search={{ version, line: node?.line, guidance: true }}
							/>
						}
					>
						Open Calibration
					</InlineLink>
				</div>
			)}
			{events.length > 0 && (
				<RunStep
					practice={check !== undefined}
					events={events}
					selection={selection}
					loading={selection.id !== undefined && detail.status === "loading"}
					detail={detail.status === "ready" ? detail.data : undefined}
				/>
			)}
		</>
	);
}
