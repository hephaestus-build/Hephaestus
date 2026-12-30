import { cn } from "cn";
import { lazy, Suspense, type ReactNode } from "react";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/integrations/items/ItemReference";
import { asDate, formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { problemStatusOf } from "@/lib/problem-detail";
import { rendersContent } from "@/lib/react-node";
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
	grouped = false,
	copyQuote,
	children,
}: {
	state: EvidenceState;
	discussion?: ReactNode;
	grouped?: boolean;
	copyQuote?: string | null;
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
	const inlineNote =
		piece.kind === "DIFF" ||
		piece.kind === "MESSAGE" ||
		piece.kind === "THREAD" ||
		piece.kind === "PASSAGE" ||
		piece.kind === "SECTION";
	const observed = piece.kind !== "QUOTE" && asDate(piece.observedAt);
	return (
		<figure
			data-agent-hidden
			className={cn(
				"grid min-w-0 grid-cols-1 gap-3 bg-card p-3 text-start text-sm wrap-anywhere text-foreground",
				!grouped && "rounded-lg border",
			)}
		>
			{piece.kind === "QUOTE" ? (
				<blockquote className="border-s-2 ps-3 whitespace-pre-wrap" dir="auto">
					{piece.quote}
				</blockquote>
			) : (
				<>
					{!grouped && piece.kind !== "HEADER" && (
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
							annotation={
								inlineNote && rendersContent(children) ? (
									<div className="min-w-0 p-3 text-sm wrap-anywhere">{children}</div>
								) : undefined
							}
						/>
					</Suspense>
				</>
			)}
			{!inlineNote && children}
			<figcaption className="grid min-w-0 gap-1 text-xs text-muted-foreground empty:hidden">
				{hasText(copyQuote) && <CopyButton value={copyQuote} aria-label="Copy passage" />}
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
