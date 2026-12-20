import { CatchBoundary } from "@tanstack/react-router";
import { Suspense } from "react";

import { Alert, AlertDescription } from "@/components/ui/alert";
import { Skeleton } from "@/components/ui/skeleton";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";

import type { AskTeamQuestionFormProps } from "./AskTeamQuestionForm";

// The form brings the field components that the decision form also loads on demand. It sits below the discussion, so
// its code loads after the page and not with it.
const askTeamQuestionForm = lazyComponent<AskTeamQuestionFormProps>(async () => {
	const form = await import("./AskTeamQuestionForm");
	return form.AskTeamQuestionForm;
});

/** Loads the form ahead of its first use, as a test or a story does, so it then renders in the same pass. */
export const loadAskTeamQuestionForm = askTeamQuestionForm.preload;

/** The form's shape while its code loads: the title, the field, the notice and Ask. */
export function AskTeamQuestionFormSkeleton() {
	return (
		<div
			aria-busy="true"
			aria-label="Loading the question form"
			role="group"
			className="flex flex-col gap-3"
		>
			<Skeleton className="h-4 w-32" />
			<Skeleton className="h-20 w-full" />
			<Skeleton className="h-4 w-3/4" />
			<Skeleton className="h-9 w-16" />
		</div>
	);
}

/** What shows in the form's place when its code could not load. */
export function AskTeamQuestionFormLoadError() {
	return (
		<Alert variant="destructive">
			<AlertDescription>
				The question form could not load. Reload the page and try again.
			</AlertDescription>
		</Alert>
	);
}

/** {@link AskTeamQuestionForm}, from code that loads on first use. */
export function LazyAskTeamQuestionForm(props: AskTeamQuestionFormProps) {
	const Form = useLazyComponent(askTeamQuestionForm);
	// React keeps a failed lazy load, so a retry cannot help: the page needs a load, which the root also reports.
	return (
		<CatchBoundary getResetKey={() => "ask"} errorComponent={AskTeamQuestionFormLoadError}>
			<Suspense fallback={<AskTeamQuestionFormSkeleton />}>
				<Form {...props} />
			</Suspense>
		</CatchBoundary>
	);
}
