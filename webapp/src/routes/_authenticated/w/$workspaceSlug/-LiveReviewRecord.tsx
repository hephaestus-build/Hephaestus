import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import {
	getEvidenceOptions,
	getMyRunStepOptions,
	getOwnResultOptions,
	getReviewResultOptions,
	getStepOptions,
} from "@/api/@tanstack/react-query.gen";
import type { RunEvent } from "@/api/types.gen";
import { SheetHistory } from "@/areas/reviews/admin/practice-reviews/RecordSheet";
import { resultHistory } from "@/areas/reviews/admin/practice-reviews/ResultLevel";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { readCoverage } from "@/areas/reviews/admin/workflows/run-evidence";
import { RunEvidence } from "@/areas/reviews/admin/workflows/RunEvidence";
import { RunStep, useStepRecords } from "@/areas/reviews/admin/workflows/RunStep";
import { findStep, stepName, workflowGraph } from "@/areas/reviews/admin/workflows/workflow-graph";
import type { LiveReviewAddress } from "@/areas/reviews/hooks/use-live-review";
import type { Check, Selection } from "@/areas/reviews/live-review/live-review";
import type { RunFeed } from "@/areas/reviews/live-review/live-review-data";
import { deliveryOutcome, withdrawalMark } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { ResultEvidence } from "@/areas/reviews/vocabulary/ResultEvidence";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import { practiceLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { InlineLink } from "@/components/ui/inline-link";
import { additionalEvidence } from "@/integrations/citations/CitationEvidence";

type Address = Pick<LiveReviewAddress, "workspaceSlug" | "reviewId" | "own">;

interface LiveReviewRecordProps extends Address {
	feed: RunFeed;
	/** The open check or step. */
	selected: Selection | undefined;
	/** The run of the open check or step, the target of a check, and the journal events that name its records. */
	current: { run: string; target?: string; events: RunEvent[] };
	check?: Check;
	/** The result that the open check recorded. */
	resultId?: string;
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
	resultId,
}: LiveReviewRecordProps) {
	return (
		<>
			{resultId !== undefined && check && (
				<Delivery
					key={resultId}
					workspaceSlug={workspaceSlug}
					reviewId={reviewId}
					own={own}
					resultId={resultId}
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
function Delivery({ workspaceSlug, reviewId, own, resultId }: Address & { resultId: string }) {
	const path = { workspaceSlug, resultId };
	const personal = useQuery({ ...getOwnResultOptions({ path }), retry: false, enabled: own });
	const operational = useQuery({
		...getReviewResultOptions({ path }),
		retry: false,
		enabled: !own,
	});
	if (own) {
		const result = personal.data;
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
							practiceTab: "results",
							observation: result.id,
							observationWork: result.item.id,
						}}
					/>
				}
			>
				Open observation
			</InlineLink>
		);
	}
	const result = operational.data;
	if (result?.reviewId !== reviewId) {
		return null;
	}
	const other = additionalEvidence(result.evidence?.citations ?? [], result.problems);
	return (
		<div className="grid min-w-0 gap-3 text-sm">
			{(result.evidenceHidden || other.citations.length > 0) && (
				<ResultEvidence hidden={result.evidenceHidden} citations={other.citations} />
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
			{(result.marks.length > 0 || result.endedAt !== null) && (
				<SheetHistory events={resultHistory(result)} />
			)}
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
	const evidence = useQuery({
		...getEvidenceOptions({ path: { workspaceSlug, run, id: target } }),
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	if (evidence.isPending) {
		return <p role="status">Loading evidence…</p>;
	}
	const detail = evidence.data;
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
