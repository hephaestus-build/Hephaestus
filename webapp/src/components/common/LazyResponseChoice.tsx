import { CatchBoundary } from "@tanstack/react-router";
import { type ReactNode, Suspense } from "react";

import { Alert, AlertDescription } from "@/components/ui/alert";
import { Skeleton } from "@/components/ui/skeleton";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";

import type { ResponseChoiceProps } from "./ResponseChoice";

// The checkbox and the field weigh more than the rest of the band, and most bands have no choice. So they load with
// the first band that has one.
const responseChoice = lazyComponent<ResponseChoiceProps>(async () => {
	const choice = await import("./ResponseChoice");
	return choice.ResponseChoice;
});

/** The choice's words while the checkbox loads, so the band keeps its height and Send does not move. */
function ResponseChoiceLoading({
	label,
	description,
}: Pick<ResponseChoiceProps, "label" | "description">) {
	return (
		<div aria-busy="true" className="flex w-full items-start gap-2">
			<Skeleton className="mt-px size-4 shrink-0 rounded-xs" />
			<div className="flex flex-1 flex-col gap-0.5 text-sm">
				<p className="leading-snug font-medium">{label}</p>
				<p className="leading-normal text-balance text-muted-foreground">{description}</p>
			</div>
		</div>
	);
}

/** What shows in the choice's place when its code could not load. The band works without it. */
function ResponseChoiceLoadError({ label }: Pick<ResponseChoiceProps, "label">) {
	return (
		<Alert variant="destructive">
			<AlertDescription>
				“{label}” could not load. To use it, reload the page before you send.
			</AlertDescription>
		</Alert>
	);
}

/** Where the choice mounts: its words while the code loads, and a message when the code cannot load. */
export function ResponseChoiceBoundary({
	label,
	description,
	children,
}: Pick<ResponseChoiceProps, "label" | "description"> & { children: ReactNode }) {
	// React keeps a failed lazy load, so a retry cannot help: the page needs a load.
	return (
		<CatchBoundary
			getResetKey={() => "choice"}
			errorComponent={() => <ResponseChoiceLoadError label={label} />}
		>
			<Suspense fallback={<ResponseChoiceLoading label={label} description={description} />}>
				{children}
			</Suspense>
		</CatchBoundary>
	);
}

/** {@link ResponseChoice}, from code that loads on first use. */
export function LazyResponseChoice(props: ResponseChoiceProps) {
	const Choice = useLazyComponent(responseChoice);
	return (
		<ResponseChoiceBoundary label={props.label} description={props.description}>
			<Choice {...props} />
		</ResponseChoiceBoundary>
	);
}
