import { useQuery } from "@tanstack/react-query";
import { Link, createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import {
	getReviewOptions,
	getEvidenceOptions,
	getReviewResultOptions,
	getStepOptions,
} from "@/api/@tanstack/react-query.gen";
import { calibrationWorkflow, getReview } from "@/api/sdk.gen";
import type { RunEvent, ReviewDetail } from "@/api/types.gen";
import { readCoverage } from "@/areas/reviews/admin/workflows/run-evidence";
import { runHistory, runState, runReason } from "@/areas/reviews/admin/workflows/run-history";
import { RunEvidence } from "@/areas/reviews/admin/workflows/RunEvidence";
import { RunPage, type RunPageProps } from "@/areas/reviews/admin/workflows/RunPage";
import { RunStep, useStepRecords } from "@/areas/reviews/admin/workflows/RunStep";
import { workflowGraph } from "@/areas/reviews/admin/workflows/workflow-graph";
import { useRunJournal } from "@/areas/reviews/hooks/use-run-journal";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { refText } from "@/integrations/items/sentence";
import { workspaceAdminHead } from "@/lib/page-title";

function visibleRun(review: ReviewDetail, run: string) {
	if (review.audience !== "OPERATIONAL") {
		return;
	}
	return review.runs.find(
		(item) => item.run === run && (item.kind === "review" || item.kind === "test"),
	);
}

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/runs/$reviewId/$run")({
	head: workspaceAdminHead("Run"),
	loader: async ({ params: { workspaceSlug, reviewId, run }, abortController }) => {
		const { signal } = abortController;
		const { data } = await getReview({
			path: { workspaceSlug, reviewId },
			signal,
			throwOnError: true,
		});
		const record = visibleRun(data, run);
		if (record?.workflow == null || record.version == null) {
			return null;
		}
		const response = await calibrationWorkflow({
			path: { workspaceSlug },
			body: { workflow: record.workflow, version: record.version },
			signal,
		});
		const graph = workflowGraph.safeParse(response.data?.graph);
		return {
			graph: graph.data,
			ordinal: response.data?.versions.find((item) => item.id === record.version)?.version,
		};
	},
	component: RunRoute,
});
function RunRoute() {
	const { workspaceSlug, reviewId, run } = Route.useParams();
	return (
		<Run
			key={JSON.stringify([workspaceSlug, reviewId, run])}
			workspaceSlug={workspaceSlug}
			reviewId={reviewId}
			run={run}
		/>
	);
}
function Run({
	workspaceSlug,
	reviewId,
	run,
}: {
	workspaceSlug: string;
	reviewId: string;
	run: string;
}) {
	const definition = Route.useLoaderData();
	const graph = definition?.graph;
	const [chosen, select] = useState<Parameters<RunPageProps["onOpen"]>[0]>();
	const review = useQuery({
		...getReviewOptions({ path: { workspaceSlug, reviewId } }),
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	const summary = review.data && visibleRun(review.data, run);
	const events = useRunJournal(
		workspaceSlug,
		reviewId,
		run,
		false,
		!review.isError && summary !== undefined,
	);
	if (review.isError || events.isError) {
		return (
			<QueryErrorAlert title="We could not load this run" error={review.error ?? events.error} />
		);
	}
	if (!review.data) {
		return <p role="status">Loading review…</p>;
	}
	if (!summary) {
		return <p>This run is unavailable.</p>;
	}
	if (!events.data) {
		return <p role="status">Loading steps…</p>;
	}
	const { steps, practices, group, byStep, byTarget } = runHistory(
		summary,
		review.data,
		events.data,
		graph?.sequence ?? [],
	);
	const target = review.data.outcomes.find(
		(item) => item.run === run && item.target === chosen?.id,
	);
	let selected: RunPageProps["selected"];
	if (chosen?.kind === "practice" && target) {
		const calls = byTarget
			.get(target.target)
			?.filter((event) => event.attempts.length > 0 || event.detailId !== undefined);
		const item = practices.find((entry) => entry.id === target.target);
		selected = {
			...chosen,
			content: (
				<>
					{calls && calls.length > 0 && (
						<Step
							key={chosen.id}
							events={calls}
							practice
							hasResult={target.verdict !== undefined}
						/>
					)}
					<Evidence
						key={`${target.target}-evidence`}
						id={chosen.id}
						resultId={target.resultId}
						name={item?.name ?? "Practice"}
					/>
				</>
			),
		};
	}
	if (chosen?.kind === "step") {
		selected = {
			...chosen,
			content: <Step key={chosen.id} events={byStep.get(chosen.id) ?? []} />,
		};
	}
	const { workflow, version } = summary;
	return (
		<RunPage
			title={refText(review.data.item.reference, "named")}
			workflow={
				workflow != null && version != null ? (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/workflows/$workflow"
								params={{ workspaceSlug, workflow }}
								search={{ version }}
							/>
						}
					>
						{graph?.name ?? workflow}
						{definition?.ordinal !== undefined && <> · Version {definition.ordinal}</>}
					</InlineLink>
				) : undefined
			}
			graph={graph ?? undefined}
			state={runState(summary.state)}
			reason={runReason(summary.reason)}
			axis={{
				start: summary.queuedAt.getTime(),
				end: (summary.endedAt ?? summary.lastProgressAt).getTime(),
			}}
			cost={summary.costUsd ?? undefined}
			tokens={events.data
				.flatMap((event) => event.attempts)
				.reduce((sum, call) => sum + call.inputTokens + call.outputTokens, 0)}
			practices={practices}
			steps={steps}
			group={group}
			selected={selected}
			onOpen={select}
		/>
	);
}
function Evidence({ id, resultId, name }: { id: string; resultId?: string; name: string }) {
	const { workspaceSlug, run } = Route.useParams();
	const evidence = useQuery({
		...getEvidenceOptions({ path: { workspaceSlug, run, id } }),
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	const result = useQuery({
		...getReviewResultOptions({ path: { workspaceSlug, resultId: resultId ?? "" } }),
		enabled: resultId !== undefined,
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	if (evidence.isError || result.isError) {
		return (
			<QueryErrorAlert
				title="We could not load the evidence"
				error={evidence.error ?? result.error}
			/>
		);
	}
	if (evidence.isLoading || result.isLoading) {
		return <p role="status">Loading evidence…</p>;
	}
	const detail = evidence.data;
	const coverage =
		detail?.state === "available" && detail.value !== undefined
			? readCoverage(detail.value, run, id)
			: undefined;
	return <RunEvidence name={name} coverage={coverage} result={result.data} />;
}
function Step({
	events,
	practice,
	hasResult,
}: {
	events: RunEvent[];
	practice?: boolean;
	hasResult?: boolean;
}) {
	const { workspaceSlug, run } = Route.useParams();
	const selection = useStepRecords(events, undefined, hasResult);
	const { id } = selection;
	const detail = useQuery({
		...getStepOptions({ path: { workspaceSlug, run, path: id ?? "" } }),
		enabled: id != null,
		gcTime: 0,
		staleTime: 0,
		retry: false,
	});
	return (
		<RunStep
			practice={practice}
			events={events}
			selection={selection}
			loading={detail.isLoading}
			detail={detail.isError ? undefined : detail.data}
		/>
	);
}
