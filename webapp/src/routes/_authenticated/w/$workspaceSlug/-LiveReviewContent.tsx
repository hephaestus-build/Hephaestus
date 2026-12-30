import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useState, type ReactElement, type ReactNode } from "react";
import {
	cancelReviewMutation,
	getMyReviewQueryKey,
	getEvidenceOptions,
	getMyRunStepOptions,
	getOwnResultOptions,
	getReviewQueryKey,
	getReviewResultOptions,
	getStepOptions,
} from "@/api/@tanstack/react-query.gen";
import { repeatMyCheck, stopMyReview } from "@/api/sdk.gen";
import type { RunEvent } from "@/api/types.gen";
import { SheetHistory } from "@/areas/reviews/admin/practice-reviews/RecordSheet";
import { resultHistory } from "@/areas/reviews/admin/practice-reviews/ResultLevel";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { readCoverage } from "@/areas/reviews/admin/workflows/run-evidence";
import { RunEvidence } from "@/areas/reviews/admin/workflows/RunEvidence";
import { RunStep, useStepRecords } from "@/areas/reviews/admin/workflows/RunStep";
import { findStep, stepName, workflowGraph } from "@/areas/reviews/admin/workflows/workflow-graph";
import { useLiveReview, type LiveReviewAddress } from "@/areas/reviews/hooks/use-live-review";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import type { Check, Selection } from "@/areas/reviews/live-review/live-review";
import {
	selectedEvents,
	selectionAddress,
	selectionAt,
	type RunFeed,
} from "@/areas/reviews/live-review/live-review-data";
import { LiveReview } from "@/areas/reviews/live-review/LiveReview";
import { deliveryOutcome, withdrawalMark } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { ResultEvidence } from "@/areas/reviews/vocabulary/ResultEvidence";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import { practiceLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { additionalEvidence } from "@/integrations/citations/CitationEvidence";
import type { ReviewPlace } from "./-review-search";

interface LiveReviewContentProps extends LiveReviewAddress {
	/** Shown for a review without a workflow run that the reader may see. */
	fallback: ReactElement;
	/** The place that the address names. Without it the page keeps the place itself. */
	place?: ReviewPlace;
	onPlaceChange?: (place: ReviewPlace) => void;
}

export function LiveReviewContent({
	fallback,
	place,
	onPlaceChange,
	...address
}: LiveReviewContentProps) {
	const { workspaceSlug, reviewId, own } = address;
	const navigate = useNavigate();
	const client = useQueryClient();
	const live = useLiveReview(address);
	const [kept, keep] = useState<ReviewPlace>({});
	const path = { workspaceSlug, reviewId };
	const refresh = async () =>
		client.invalidateQueries({
			queryKey: own ? getMyReviewQueryKey({ path }) : getReviewQueryKey({ path }),
		});
	const stop = useMutation({
		mutationFn: async (run: string) =>
			stopMyReview({ path: { workspaceSlug, review: reviewId, run }, throwOnError: true }),
		retry: false,
		onSuccess: refresh,
	});
	const cancel = useMutation({ ...cancelReviewMutation(), onSuccess: refresh });
	const request = useRequestPracticeReview(workspaceSlug);

	if (live.absent) {
		return fallback;
	}
	const { state, review, stoppable } = live;
	const selected = state.status === "ready" ? selectionAt(state.review, place ?? kept) : undefined;
	const select = (next?: Selection) => {
		const target = { step: undefined, part: undefined, ...selectionAddress(next) };
		(onPlaceChange ?? keep)(target);
	};
	const check =
		state.status === "ready" && selected?.kind === "check"
			? state.review.checks.find((item) => item.id === selected.id)
			: undefined;
	const current =
		state.status === "ready" ? selectedEvents(live.histories, state.review, selected) : undefined;
	const feed = live.feeds.find((item) => item.summary.run === current?.run);
	const target = review?.outcomes.find(
		(item) => item.run === current?.run && item.target === current.target,
	);
	const itemId = review?.item.id;

	let cancelAction: Parameters<typeof LiveReview>[0]["cancel"];
	if (own && stoppable !== undefined) {
		cancelAction = {
			pending: stop.isPending,
			failed: stop.isError ? "Couldn’t cancel the review." : undefined,
			run: () => stop.mutate(stoppable),
		};
	} else if (!own) {
		cancelAction = {
			pending: cancel.isPending,
			failed: cancel.isError ? "Couldn’t cancel the review." : undefined,
			run: () => cancel.mutate({ path }),
		};
	}

	return (
		<LiveReview
			state={state}
			selected={selected}
			onSelect={select}
			reconnecting={live.reconnecting}
			cancel={cancelAction}
			repeat={
				itemId === undefined
					? undefined
					: {
							pending: request.asking === itemId,
							run: (question) => {
								void request.askAndSettle(itemId, question).then((outcome) => {
									if (outcome?.status === "SUBMITTED" && outcome.reviewId !== undefined) {
										void navigate({
											to: "/w/$workspaceSlug/reviews/$reviewId",
											params: { workspaceSlug, reviewId: outcome.reviewId },
											search: { view: own ? undefined : "workspace" },
										});
									}
								});
							},
						}
			}
			checkActions={
				own
					? (item) => <Repeat workspaceSlug={workspaceSlug} review={reviewId} check={item} />
					: undefined
			}
			workflowLink={
				own
					? undefined
					: (run, name): ReactNode => {
							const summary = live.feeds.find((item) => item.summary.run === run.id)?.summary;
							return summary?.workflow !== undefined && summary.version !== undefined ? (
								<InlineLink
									render={
										<Link
											to="/w/$workspaceSlug/admin/workflows/$workflow"
											params={{ workspaceSlug, workflow: summary.workflow }}
											search={{ version: summary.version }}
										/>
									}
								>
									{name}
								</InlineLink>
							) : (
								name
							);
						}
			}
			record={
				current &&
				feed && (
					<>
						{target?.resultId !== undefined && check && (
							<Delivery
								key={target.resultId}
								workspaceSlug={workspaceSlug}
								reviewId={reviewId}
								own={own}
								resultId={target.resultId}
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
				)
			}
		/>
	);
}

/** What the page does not hold of a recorded result: its other evidence, and where its feedback went. */
function Delivery({
	workspaceSlug,
	reviewId,
	own,
	resultId,
}: Pick<LiveReviewAddress, "workspaceSlug" | "reviewId" | "own"> & { resultId: string }) {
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

function Repeat({
	workspaceSlug,
	review,
	check,
}: {
	workspaceSlug: string;
	review: string;
	check: Check;
}) {
	const action = useMutation({
		mutationFn: async () => {
			const { data } = await repeatMyCheck({
				path: { workspaceSlug, review, run: check.run, target: check.step ?? "" },
				throwOnError: true,
			});
			return data;
		},
		retry: false,
	});
	if (action.data?.reviewId !== undefined) {
		return (
			<ReviewLink workspaceSlug={workspaceSlug} reviewId={action.data.reviewId}>
				Open new review
			</ReviewLink>
		);
	}
	return (
		<>
			<Button
				size="sm"
				variant="outline"
				pending={action.isPending}
				onClick={() => action.mutate()}
			>
				{action.isPending ? "Requesting check…" : "Run again"}
			</Button>
			{(action.isError || action.isSuccess) && (
				<span role="alert" className="text-sm">
					{action.data?.reasonLabel?.text ?? "Couldn’t start this check."}
				</span>
			)}
		</>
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
}: Pick<LiveReviewAddress, "workspaceSlug" | "reviewId" | "own"> & {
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
