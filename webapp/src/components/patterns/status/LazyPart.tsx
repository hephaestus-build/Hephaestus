import { CatchBoundary } from "@tanstack/react-router";
import { AlertCircleIcon } from "lucide-react";
import { type ReactNode, Suspense } from "react";

import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { type LazyComponent, useLazyComponent } from "@/lib/lazy-component";

export interface LazyPartProps<P extends object> {
	part: LazyComponent<P>;
	partProps: P;
	/** Holds the place of the part while its code loads: the shape that the part has without data. */
	fallback?: ReactNode;
	/** What the reader misses when the code does not load, such as "activity". Leave it out for a control beside a part that says so. */
	what?: string;
}

/**
 * A part of a page that loads its code when it first opens. The rest of the page stays usable while
 * the code loads, and also when it cannot load, as after a deploy removed the file.
 *
 * React keeps a failed lazy load, so the way out is a reload of the page and not a retry.
 */
export function LazyPart<P extends object>({ part, partProps, fallback, what }: LazyPartProps<P>) {
	return (
		<CatchBoundary
			getResetKey={() => "part"}
			errorComponent={() => what !== undefined && <PartUnavailable what={what} />}
		>
			<Suspense fallback={fallback}>
				<LoadedPart part={part} partProps={partProps} />
			</Suspense>
		</CatchBoundary>
	);
}

function LoadedPart<P extends object>({
	part,
	partProps,
}: Pick<LazyPartProps<P>, "part" | "partProps">) {
	const Part = useLazyComponent(part);
	return <Part {...partProps} />;
}

function PartUnavailable({ what }: { what: string }) {
	return (
		<Alert variant="destructive" urgent>
			<AlertCircleIcon />
			<AlertTitle>We could not load {what}</AlertTitle>
			<AlertDescription>
				Hephaestus may have been updated since you opened this page. Reload it for the latest
				version.
			</AlertDescription>
			<AlertAction>
				<Button variant="outline" size="sm" onClick={() => window.location.reload()}>
					Reload page
				</Button>
			</AlertAction>
		</Alert>
	);
}
