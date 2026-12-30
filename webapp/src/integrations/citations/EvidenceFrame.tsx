import { lazy, Suspense, type ReactNode } from "react";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/integrations/items/ItemReference";
import { asDate, formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import type { EvidenceState } from "./readers";

const Content = lazy(async () => {
	const module = await import("./EvidenceExcerpt");
	return { default: module.Content };
});

export function Unavailable() {
	return <p className="text-sm text-muted-foreground">This evidence isn’t available.</p>;
}

/** Render the one occurrence that the server released. Its omissions describe this copy. */
export function EvidenceExcerpt({
	state,
	discussion: discussionLink,
	children,
}: {
	state: EvidenceState;
	discussion?: ReactNode;
	children?: ReactNode;
}) {
	if (state.status === "loading") {
		return (
			<>
				<LoadingRegion label="Loading evidence…">
					<div className="grid gap-2">
						<Skeleton className="h-4 w-2/3" aria-hidden />
						<Skeleton className="h-16 w-full" aria-hidden />
					</div>
				</LoadingRegion>
				{children}
			</>
		);
	}
	if (state.status === "error") {
		return (
			<>
				<QueryErrorAlert
					title="Couldn’t load this evidence"
					error={{ status: problemStatusOf(state.error) }}
					onRetry={state.onRetry}
					pending={state.pending}
					retrySubject="evidence"
				/>
				{children}
			</>
		);
	}
	const { piece } = state;
	if (
		piece.kind === "UNAVAILABLE" ||
		(piece.kind !== "QUOTE" && !isAvailableReference(piece.source))
	) {
		return (
			<div className="grid gap-2 rounded-lg border p-3">
				<Unavailable />
				{children}
			</div>
		);
	}
	const observed = piece.kind !== "QUOTE" && asDate(piece.observedAt);
	return (
		<figure
			data-agent-hidden
			className="grid min-w-0 grid-cols-1 gap-3 rounded-lg border bg-card p-3 text-start text-sm wrap-anywhere text-foreground"
		>
			{piece.kind === "QUOTE" ? (
				<blockquote className="border-s-2 ps-3 whitespace-pre-wrap" dir="auto">
					{piece.quote}
				</blockquote>
			) : (
				<>
					{piece.kind !== "HEADER" && (
						<div>
							<ItemReference to={piece.source} level="placed" />
						</div>
					)}
					<Suspense
						fallback={
							<LoadingRegion label="Loading evidence…">
								<Skeleton className="h-16 w-full" aria-hidden />
							</LoadingRegion>
						}
					>
						<Content
							piece={piece}
							discussionLink={discussionLink}
							annotation={piece.kind === "DIFF" ? children : undefined}
						/>
					</Suspense>
				</>
			)}
			{piece.kind !== "DIFF" && children}
			<figcaption className="grid min-w-0 gap-1 text-xs text-muted-foreground empty:hidden">
				{observed instanceof Date && (
					<span>
						Observed <time dateTime={observed.toISOString()}>{formatDateTime(observed)}</time>
					</span>
				)}
				{piece.omissions.map((omission, index) => (
					<p key={index} dir="auto">
						{omission}
					</p>
				))}
				{piece.kind !== "QUOTE" && hasText(piece.version) && (
					<Collapsible>
						<CollapsibleSummary>Version</CollapsibleSummary>
						<CollapsibleContent>
							<code dir="ltr">{piece.version}</code>
						</CollapsibleContent>
					</Collapsible>
				)}
			</figcaption>
		</figure>
	);
}
