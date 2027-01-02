import { CatchBoundary } from "@tanstack/react-router";
import { type ReactNode, Suspense } from "react";

import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";

import type { DecisionFormProps } from "@/modules/reviews/disputes/DecisionForm";
import type { DisputeFormProps } from "@/modules/reviews/disputes/DisputeForm";

/** Most readers write nothing, so the code of each form loads when somebody opens it. */
const disputeForm = lazyComponent<DisputeFormProps>(async () => {
	const form = await import("@/modules/reviews/disputes/DisputeForm");
	return form.DisputeForm;
});

const decisionForm = lazyComponent<DecisionFormProps>(async () => {
	const form = await import("@/modules/reviews/disputes/DecisionForm");
	return form.DecisionForm;
});

/** Loads both forms ahead of their first use, as a story that opens one does. */
export async function loadReviewForms() {
	await Promise.all([disputeForm.preload(), decisionForm.preload()]);
}

export function LazyDisputeForm(props: DisputeFormProps) {
	const Form = useLazyComponent(disputeForm);
	return (
		<FormLoads>
			<Form {...props} />
		</FormLoads>
	);
}

export function LazyDecisionForm(props: DecisionFormProps) {
	const Form = useLazyComponent(decisionForm);
	return (
		<FormLoads>
			<Form {...props} />
		</FormLoads>
	);
}

function FormLoads({ children }: { children: ReactNode }) {
	return (
		<CatchBoundary getResetKey={() => "review-form"} errorComponent={FormUnavailable}>
			<Suspense
				fallback={
					<LoadingRegion label="Loading the form…">
						<Skeleton className="h-48 w-full" />
					</LoadingRegion>
				}
			>
				{children}
			</Suspense>
		</CatchBoundary>
	);
}

/** The code of the form did not load, for example because a deploy removed the file that this tab asks for. */
function FormUnavailable() {
	return (
		<p role="alert" className="text-sm text-destructive">
			We could not open the form. Reload the page and try again.
		</p>
	);
}
