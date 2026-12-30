import { useMutation, useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useEffect, useState, type ReactElement } from "react";
import {
	calibrationWorkflowMutation,
	getMyReviewOptions,
	getReviewOptions,
	getMyRunPageOptions,
	getMyRunStepOptions,
	getStepOptions,
	getOwnResultOptions,
	getReviewResultOptions,
} from "@/api/@tanstack/react-query.gen";
import { repeatMyCheck, stopMyReview } from "@/api/sdk.gen";
import type { RunSummary, FollowedItemTrace, ReviewDetail } from "@/api/types.gen";
import { ObservationFeedback } from "@/areas/mentor/feedback/ObservationFeedback";
import { prefillConversationDraft } from "@/areas/mentor/lib/composer-drafts";
import { SheetHistory } from "@/areas/reviews/admin/practice-reviews/RecordSheet";
import { ResultEvidence } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { resultHistory } from "@/areas/reviews/admin/practice-reviews/ResultLevel";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewFindings } from "@/areas/reviews/admin/workflows/ReviewFindings";
import { runHistory, runState, runReason } from "@/areas/reviews/admin/workflows/run-history";
import { RunPage, type RunPageProps } from "@/areas/reviews/admin/workflows/RunPage";
import { unavailableText, RunStep, useStepRecords } from "@/areas/reviews/admin/workflows/RunStep";
import {
	runGraph,
	workflowGraph,
	findStep,
	stepName,
} from "@/areas/reviews/admin/workflows/workflow-graph";
import { useRunJournal } from "@/areas/reviews/hooks/use-run-journal";
import { ReviewResultDetails } from "@/areas/reviews/profile/ReviewResultRow";
import { deliveryOutcome, withdrawalMark } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { feedbackSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";

import { Button } from "@/components/ui/button";

import { InlineLink } from "@/components/ui/inline-link";
import { useConversationAnswers } from "@/hooks/use-conversation-in-navigation";
import { ItemReference } from "@/integrations/items/ItemReference";

interface Address {
	workspaceSlug: string;
	reviewId: string;
	own: boolean;
}
type Selection = NonNullable<Parameters<RunPageProps["onOpen"]>[0]> & { run: string };
interface RunPath {
	workspaceSlug: string;
	review: string;
	run: string;
}

export function RunReview({
	fallback,
	requestedRun,
	...address
}: Address & { fallback: ReactElement; requestedRun?: string }) {
	const { workspaceSlug, reviewId, own } = address;
	const path = { workspaceSlug, reviewId };
	const options = { gcTime: 0, staleTime: 0, retry: false };
	const personal = useQuery({ ...getMyReviewOptions({ path }), ...options, enabled: own });
	const admin = useQuery({ ...getReviewOptions({ path }), ...options, enabled: !own });
	const query = own ? personal : admin;
	const [selected, select] = useState<Selection>();
	if (query.isError) {
		return query.data ? <p role="alert">This review is unavailable.</p> : fallback;
	}
	const review = query.data;
	if (!review) {
		return <p role="status">Loading review…</p>;
	}
	if (review.runs.length === 0 || ("audience" in review && review.audience !== "OPERATIONAL")) {
		return fallback;
	}
	const { outcomes } = review;
	const runs = review.runs.filter((row) => requestedRun === undefined || requestedRun === row.run);
	if (runs.length === 0) {
		return fallback;
	}
	const visible = outcomes
		.filter((item) => runs.some((run) => run.run === item.run))
		.map((item) => ({
			...item,
			practiceName:
				item.practiceName ??
				("practices" in review
					? review.practices.find(
							(entry) => entry.practiceVersionId === String(item.practiceVersionId),
						)?.practiceName
					: undefined) ??
				"Practice",
		}));
	const feedback =
		"review" in review ? review.review.feedbackAfterReview : review.feedbackAfterReview;
	const work = feedbackSentence(feedback, "work");
	const personalFeedback = own ? feedbackSentence(feedback, "personal") : undefined;
	const trace = selected && runs.some((row) => row.run === selected.run) ? selected : undefined;

	return (
		<div className="min-w-0 space-y-5 text-sm wrap-anywhere" data-agent-hidden="">
			<div hidden={Boolean(trace)} className="space-y-4">
				<ItemReference to={review.item.reference} level="named" />
				<ReviewFindings
					visible={visible}
					stopping={review.live.stopping}
					answer={(resultId) => <Answer {...address} resultId={resultId} />}
					onOpen={(item) => select({ kind: "practice", id: item.target, run: item.run })}
					repeat={
						own
							? (item) => (
									<Repeat
										path={{ workspaceSlug, review: reviewId, run: item.run }}
										target={item.target}
									/>
								)
							: undefined
					}
				/>
				{work !== undefined && <p>{work}</p>}
				{personalFeedback !== undefined && <p>{personalFeedback}</p>}
				<h2 className="text-base font-semibold">How it was done</h2>
			</div>
			{runs.map((summary, index) => (
				<div key={summary.run} hidden={trace !== undefined && trace.run !== summary.run}>
					<Journal
						{...address}
						review={review}
						summary={summary}
						first={index === 0}
						selected={trace?.run === summary.run ? trace : undefined}
						select={select}
					/>
				</div>
			))}
		</div>
	);
}

function Answer({
	workspaceSlug,
	reviewId,
	own,
	resultId,
	versioned,
}: Address & { resultId: string; versioned?: boolean }) {
	const path = { workspaceSlug, resultId };
	const navigate = useNavigate();
	const ask = useConversationAnswers();
	const options = { gcTime: 0, staleTime: 0, retry: false };
	const personal = useQuery({ ...getOwnResultOptions({ path }), ...options, enabled: own });
	const operational = useQuery({ ...getReviewResultOptions({ path }), ...options, enabled: !own });
	const query = own ? personal : operational;
	if (query.isPending || query.isFetching) {
		return <p role="status">Loading evidence…</p>;
	}
	const result = query.data;
	if (query.isError || !result || result.id !== resultId || result.reviewId !== reviewId) {
		return <p>This observation is unavailable.</p>;
	}
	return (
		<div className="grid gap-3">
			{versioned === true && result.practiceVersionNumber != null && (
				<p>Practice version {result.practiceVersionNumber}</p>
			)}
			<p>{result.summary}</p>
			{"evidenceHidden" in result ? (
				<>
					<ResultEvidence
						hidden={result.evidenceHidden}
						citations={[
							...(result.evidence?.citations ?? []),
							...result.problems.flatMap((problem) => problem.citations),
						]}
					/>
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
				</>
			) : (
				<ReviewResultDetails
					ownEvidence
					result={result}
					onAsk={
						ask
							? () => {
									prefillConversationDraft(
										workspaceSlug,
										`What can I learn from my observation ${resultId}?`,
									);
									void navigate({
										to: "/w/$workspaceSlug/conversation",
										params: { workspaceSlug },
									});
								}
							: undefined
					}
					renderFeedback={(feedback) => (
						<ObservationFeedback
							feedback={feedback}
							links={{
								conversation: (
									<Link to="/w/$workspaceSlug/conversation" params={{ workspaceSlug }} />
								),
							}}
						/>
					)}
				/>
			)}
		</div>
	);
}

function Repeat({ path, target }: { path: RunPath; target: string }) {
	const action = useMutation({
		mutationFn: async () => {
			const { data } = await repeatMyCheck({ path: { ...path, target }, throwOnError: true });
			return data;
		},
		retry: false,
	});
	if (action.data?.reviewId !== undefined) {
		return (
			<ReviewLink workspaceSlug={path.workspaceSlug} reviewId={action.data.reviewId}>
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
				<span role="alert">{action.data?.reasonLabel?.text ?? "Couldn’t start this check."}</span>
			)}
		</>
	);
}

function Journal({
	workspaceSlug,
	reviewId,
	summary,
	review,
	own,
	first,
	selected,
	select,
}: Address & {
	summary: RunSummary;
	review: FollowedItemTrace | ReviewDetail;
	first: boolean;
	selected?: Selection;
	select: (value?: Selection) => void;
}) {
	const { run, workflow, version } = summary;
	const path = { workspaceSlug, review: reviewId, run };
	const page = useQuery({
		...getMyRunPageOptions({ path }),
		enabled: own,
		gcTime: 0,
		retry: false,
	});
	const { mutate, data: definition } = useMutation(calibrationWorkflowMutation());
	useEffect(() => {
		if (!own && workflow !== undefined && version !== undefined) {
			mutate({ path: { workspaceSlug }, body: { workflow, version } });
		}
	}, [mutate, own, workflow, version, workspaceSlug]);
	const published = workflowGraph.safeParse(definition?.graph).data;
	const graph = own ? runGraph.safeParse(page.data?.graph).data : published;
	const journal = useRunJournal(
		workspaceSlug,
		reviewId,
		run,
		own,
		!own || (!page.isError && page.data?.availability === "available"),
	);
	const stop = useMutation({
		mutationFn: async () => stopMyReview({ path, throwOnError: true }),
		retry: false,
	});
	const events = journal.data ?? [];
	const history = runHistory(summary, review, events, graph?.sequence ?? []);
	const ordinal = definition?.versions.find((item) => item.id === version)?.version;
	const name = graph?.name ?? workflow;
	const caption =
		ordinal === undefined || name === undefined ? name : `${name} · Version ${ordinal}`;
	if (
		page.isError ||
		journal.isError ||
		(own && page.data !== undefined && page.data.availability !== "available")
	) {
		return (
			<section>
				{selected && (
					<Button variant="ghost" onClick={() => select()}>
						Back to review
					</Button>
				)}
				<p role="alert">
					{unavailableText(page.data?.availability, "The run history is unavailable.")}
				</p>
			</section>
		);
	}
	return (
		<>
			{journal.paused && <p role="status">Reconnecting…</p>}
			{first && page.data?.canStop === true && !selected && (
				<Button
					variant="outline"
					pending={stop.isPending}
					disabled={stop.isSuccess || review.live.stopping}
					onClick={() => stop.mutate()}
				>
					{stop.isPending || stop.isSuccess || review.live.stopping ? "Stopping…" : "Stop review"}
				</Button>
			)}
			{stop.isError && <p role="alert">Couldn’t stop the review.</p>}
			<RunPage
				embedded
				title="Review"
				workflow={
					!own && workflow !== undefined && version !== undefined ? (
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/admin/workflows/$workflow"
									params={{ workspaceSlug, workflow }}
									search={{ version }}
								/>
							}
						>
							{caption}
						</InlineLink>
					) : (
						caption
					)
				}
				graph={graph}
				state={runState(summary.state)}
				reason={runReason(summary.reason)}
				steps={history.steps}
				practices={history.practices}
				group={history.group}
				cost={summary.costUsd}
				tokens={events
					.flatMap((event) => event.attempts)
					.reduce((sum, call) => sum + call.inputTokens + call.outputTokens, 0)}
				axis={{
					start: summary.queuedAt.getTime(),
					end: (summary.endedAt ?? summary.lastProgressAt).getTime(),
				}}
				onOpen={(item) => select(item ? { ...item, run } : undefined)}
				selected={
					selected && {
						...selected,
						content: (
							<CheckTrace
								key={selected.id}
								workspaceSlug={workspaceSlug}
								reviewId={reviewId}
								own={own}
								review={review}
								summary={summary}
								history={history}
								graph={graph}
								caption={caption}
								published={published}
								selected={selected}
							/>
						),
					}
				}
			/>
		</>
	);
}

function CheckTrace({
	workspaceSlug,
	reviewId,
	own,
	review,
	summary,
	history,
	graph,
	caption,
	published,
	selected,
}: Address & {
	review: FollowedItemTrace | ReviewDetail;
	summary: RunSummary;
	history: ReturnType<typeof runHistory>;
	graph: ReturnType<typeof runGraph.parse> | undefined;
	caption: string | undefined;
	published: ReturnType<typeof workflowGraph.parse> | undefined;
	selected: Selection;
}) {
	const { run, workflow, version } = summary;
	const path = { workspaceSlug, review: reviewId, run };
	const current =
		(selected.kind === "practice" ? history.byTarget : history.byStep).get(selected.id) ?? [];
	const target = review.outcomes.find((item) => item.target === selected.id && item.run === run);
	const selection = useStepRecords(current, graph?.sequence, target?.verdict !== undefined);
	const nodeId = current.find((event) => event.detailId === selection.id)?.node ?? selected.id;
	const node = published ? findStep(published.sequence, nodeId) : undefined;
	const enabled = selection.id !== undefined;
	const stepPath = { ...path, path: selection.id ?? "" };
	const mine = useQuery({
		...getMyRunStepOptions({ path: stepPath }),
		enabled: own && enabled,
		gcTime: 0,
		retry: false,
	});
	const other = useQuery({
		...getStepOptions({ path: { workspaceSlug, run, path: stepPath.path } }),
		enabled: !own && enabled,
		gcTime: 0,
		retry: false,
	});
	const detail = own ? mine : other;
	const check = history.practices.find((item) => item.id === selected.id);
	return (
		<>
			{target && <h2 className="text-base font-semibold">{target.practiceName}</h2>}
			<p>{caption}</p>
			{!own && workflow !== undefined && version !== undefined && (
				<div className="flex flex-wrap gap-3">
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
			{check?.reason !== undefined && <p>{check.reason}</p>}
			{check?.unanswered !== undefined && check.unanswered > 0 && (
				<p>
					{check.unanswered} of {check.parts} parts ended without an answer.
				</p>
			)}
			{target?.resultId !== undefined && (
				<Answer
					workspaceSlug={workspaceSlug}
					reviewId={reviewId}
					own={own}
					resultId={target.resultId}
					versioned
				/>
			)}
			<RunStep
				title={!target && node ? stepName(node) : undefined}
				practice={selected.kind === "practice"}
				events={current}
				selection={selection}
				loading={detail.isLoading}
				detail={detail.isError ? undefined : detail.data}
			/>
		</>
	);
}
