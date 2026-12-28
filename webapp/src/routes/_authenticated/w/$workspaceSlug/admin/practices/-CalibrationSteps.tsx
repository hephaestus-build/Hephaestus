import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { getReviewStepOptions, listReviewStepsOptions } from "@/api/@tanstack/react-query.gen";
import { ReviewStepList } from "@/areas/reviews/admin/practice-reviews/ReviewStepList";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface Path {
	workspaceSlug: string;
	reviewId: string;
}

export function CalibrationSteps({ path }: { path: Path }) {
	return (
		<Collapsible>
			<CollapsibleSummary>View steps</CollapsibleSummary>
			<CollapsibleContent>
				<Steps path={path} />
			</CollapsibleContent>
		</Collapsible>
	);
}
function Steps({ path }: { path: Path }) {
	const options = listReviewStepsOptions({ path });
	const list = useQuery({
		...options,
		gcTime: 0,
		staleTime: 0,
		retry: false,
		refetchInterval: 15_000,
	});
	useQueryReadRefusal(options.queryKey, list.isError, list.error);
	const [selected, select] = useState<string>();
	if (list.isPending || !list.isFetchedAfterMount) {
		return <p>Loading steps…</p>;
	}
	if (list.isError || list.data.contentState !== "SHOWN" || list.data.reviewId !== path.reviewId) {
		return <p>These steps are unavailable.</p>;
	}
	const { steps } = list.data;
	if (steps.length === 0) {
		return <p>No steps were recorded for this run.</p>;
	}
	const readable = steps.filter(
		(step) => step.contents === "STORED" && step.reason !== "READ_DENIED",
	);
	const step = readable.find((row) => row.id === selected);
	return (
		<div className="space-y-2">
			{!steps.some((row) => row.kind === "READ") && <p>No read step was recorded.</p>}
			<p>A step shows what the workflow did. It cannot tell you whether the answer was right.</p>
			<ReviewStepList steps={steps} />
			{readable.map((row) => (
				<Button
					key={row.id}
					variant="outline"
					size="sm"
					onClick={() => select(row === step ? undefined : row.id)}
				>
					{row === step ? "Close" : "Open"} {row.name} · {row.id}
				</Button>
			))}
			{step && <StepDetail key={step.id} path={{ ...path, stepId: step.id }} />}
		</div>
	);
}
function StepDetail({ path }: { path: Path & { stepId: string } }) {
	const options = getReviewStepOptions({ path });
	const query = useQuery({
		...options,
		gcTime: 0,
		staleTime: 0,
		retry: false,
		refetchInterval: 15_000,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (query.isPending || !query.isFetchedAfterMount) {
		return <p>Loading the step…</p>;
	}
	if (
		query.isError ||
		query.data.step.id !== path.stepId ||
		query.data.step.reason === "READ_DENIED" ||
		query.data.step.contents !== "STORED"
	) {
		return <p>This step is unavailable.</p>;
	}
	return (
		<pre className="wrap-anywhere whitespace-pre-wrap">
			{query.data.error ?? JSON.stringify(query.data.output, null, 2)}
		</pre>
	);
}
