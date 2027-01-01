import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import {
	getEvidenceOptions,
	getMyRunStepOptions,
	getOwnCheckOptions,
	getReviewCheckOptions,
	getStepOptions,
} from "@/api/@tanstack/react-query.gen";
import type { RunEvent } from "@/api/types.gen";
import type { LiveReviewAddress } from "@/areas/reviews/hooks/use-live-review";
import { resultHistory } from "@/areas/reviews/runs/admin/CheckLevel";
import { SheetHistory } from "@/areas/reviews/runs/admin/RecordSheet";
import { feedbackLevel } from "@/areas/reviews/runs/admin/review-levels";
import type { Check, Selection } from "@/areas/reviews/runs/live-review/live-review";
import type { RunFeed } from "@/areas/reviews/runs/live-review/live-review-data";
import { CheckEvidence } from "@/areas/reviews/vocabulary/CheckEvidence";
import { deliveryOutcome, withdrawalMark } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { readCoverage } from "@/areas/reviews/workflows/admin/run-evidence";
import { RunEvidence } from "@/areas/reviews/workflows/admin/RunEvidence";
import { RunStep, useStepRecords } from "@/areas/reviews/workflows/admin/RunStep";
import { findStep, stepName, workflowGraph } from "@/areas/reviews/workflows/admin/workflow-graph";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { additionalEvidence } from "@/domain/evidence/CitationEvidence";
import { FEEDBACK_DESTINATION_DEFS } from "@/domain/feedback/feedback-destination-defs";
import { practiceLevel } from "@/domain/navigation/practice-profile-address";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

type Address = Pick<LiveReviewAddress, "workspaceSlug" | "reviewId" | "own">;

interface LiveReviewRecordProps extends Address {
	feed: RunFeed;
	/** The open check or step. */
	selected: Selection | undefined;
	/** The run of the open check or step, the target of a check, and the journal events that name its records. */
	current: { run: string; target?: string; events: RunEvent[] };
	check?: Check;
	/** The result that the open check recorded. */
	checkId?: string;
}

/**
 * The stored record of the open check or step. The live page loads this module when the reader opens one, because
 * a review opens without it.
 */
export function LiveReviewRecord({
	workspaceSlug,
	reviewId,
	own,
	feed,
	selected,
	current,
	check,
	checkId,
}: LiveReviewRecordProps) {
	return (
		<>
			{checkId !== undefined && check && (
				<Delivery
					key={checkId}
					workspaceSlug={workspaceSlug}
					reviewId={reviewId}
					own={own}
					checkId={checkId}
				/>
			)}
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

/** What the page does not hold of a recorded result: its other evidence, and where its feedback went. */
function Delivery({ workspaceSlug, reviewId, own, checkId }: Address & { checkId: string }) {
	const path = { workspaceSlug, checkId };
	const personal = useEvidenceRead({ ...getOwnCheckOptions({ path }), enabled: own });
	const operational = useEvidenceRead({ ...getReviewCheckOptions({ path }), enabled: !own });
	if (own) {
		const result = personal.status === "ready" ? personal.data : undefined;
		if (result?.reviewId !== reviewId) {
			return null;
		}
		return (
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/practices"
						params={{ workspaceSlug }}
						search={{
							view: "yours",
							...detailSearch(practiceLevel(result.practiceSlug)),
							practiceTab: "checks",
							check: result.id,
							checkWork: result.item.id,
						}}
					/>
				}
			>
				Open check
			</InlineLink>
		);
	}
	const result = operational.status === "ready" ? operational.data : undefined;
	if (result?.reviewId !== reviewId) {
		return null;
	}
	const other = additionalEvidence(result.evidence?.citations ?? [], result.problems);
	return (
		<div className="grid min-w-0 gap-3 text-sm">
			{(result.evidenceHidden || other.citations.length > 0) && (
				<CheckEvidence hidden={result.evidenceHidden} citations={other.citations} />
			)}
			{result.feedback.map((entry) => {
				const facts = { ...entry, stopReason: null };
				return (
					<div key={entry.id} className="flex flex-wrap items-center gap-2">
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/admin/practices/reviews/feedback"
									params={{ workspaceSlug }}
									search={detailSearch(feedbackLevel(entry.id))}
								/>
							}
						>
							{definitionFor(FEEDBACK_DESTINATION_DEFS, entry.destination).label}
						</InlineLink>
						<StatusBadge def={withdrawalMark(facts) ?? deliveryOutcome(facts)} />
					</div>
				);
			})}
			{result.marks.length > 0 && <SheetHistory events={resultHistory(result)} />}
		</div>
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
	const evidence = useEvidenceRead(
		getEvidenceOptions({ path: { workspaceSlug, run, id: target } }),
	);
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
	const enabled = selection.id !== undefined;
	const stepPath = selection.id ?? "";
	const mine = useQuery({
		...getMyRunStepOptions({ path: { workspaceSlug, review: reviewId, run, path: stepPath } }),
		enabled: own && enabled,
		gcTime: 0,
		retry: false,
	});
	const other = useQuery({
		...getStepOptions({ path: { workspaceSlug, run, path: stepPath } }),
		enabled: !own && enabled,
		gcTime: 0,
		retry: false,
	});
	const detail = own ? mine : other;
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
					loading={detail.isLoading}
					detail={detail.isError ? undefined : detail.data}
				/>
			)}
		</>
	);
}
