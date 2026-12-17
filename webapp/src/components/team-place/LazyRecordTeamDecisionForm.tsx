import { CatchBoundary } from "@tanstack/react-router";
import { Suspense } from "react";

import { Alert, AlertDescription } from "@/components/ui/alert";
import { Skeleton } from "@/components/ui/skeleton";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";

import type { RecordTeamDecisionFormProps } from "./RecordTeamDecisionForm";

// The form brings its fields, the radio group and the number formatting, and a member opens it on one problem at a
// time. Thus, its code loads when the first form opens and not with the page.
const recordTeamDecisionForm = lazyComponent<RecordTeamDecisionFormProps>(async () => {
	const form = await import("./RecordTeamDecisionForm");
	return form.RecordTeamDecisionForm;
});

/** Loads the form ahead of its first use, as a test or a story does, so it then renders in the same pass. */
export const loadRecordTeamDecisionForm = recordTeamDecisionForm.preload;

/** The form's shape while its code loads: the problem, the three states, the note and Record. */
export function RecordTeamDecisionFormSkeleton() {
	return (
		<div
			aria-busy="true"
			aria-label="Loading the form"
			role="group"
			className="flex flex-col gap-4"
		>
			<Skeleton className="h-4 w-3/4" />
			<div className="flex flex-col gap-2">
				<Skeleton className="h-14 w-full" />
				<Skeleton className="h-14 w-full" />
				<Skeleton className="h-14 w-full" />
			</div>
			<Skeleton className="h-24 w-full" />
			<Skeleton className="h-9 w-20" />
		</div>
	);
}

/** {@link RecordTeamDecisionForm}, from code that loads on first use. */
export function LazyRecordTeamDecisionForm(props: RecordTeamDecisionFormProps) {
	const Form = useLazyComponent(recordTeamDecisionForm);
	// React keeps a failed lazy load, so a retry cannot help: the page needs a load, which the root also reports.
	return (
		<CatchBoundary
			getResetKey={() => props.problemSummary}
			errorComponent={() => (
				<Alert variant="destructive">
					<AlertDescription>
						The form could not load. Reload the page and try again.
					</AlertDescription>
				</Alert>
			)}
		>
			<Suspense fallback={<RecordTeamDecisionFormSkeleton />}>
				<Form {...props} />
			</Suspense>
		</CatchBoundary>
	);
}
