import { cn } from "cn";
import { type ReactElement, type ReactNode, Suspense, use, useId, useLayoutEffect } from "react";
import { createPortal } from "react-dom";
import type { EvidenceDiff, EvidenceLine, WorkEvidence } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { codeCitationLocator, DIFF_SIDE_LABELS } from "@/domain/evidence/evidence-source-defs";
import { ItemPartLink } from "@/domain/items/ArrivalTarget";
import { ItemReference } from "@/domain/items/ItemReference";
import { ReviewLines, citedLine } from "@/domain/items/scm-conversation";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { asDate, formatDate, formatTime } from "@/lib/dates";
import { problemStatusOf } from "@/lib/problem-detail";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";
import {
	EvidenceLoading,
	type EvidenceState,
	PartOnly,
	ReviewedItem,
	sameItem,
	Unavailable,
} from "./evidence-scope";
import { Content } from "./EvidenceExcerpt";
import { changedLines, useEvidencePlace, useFindingDestination } from "./finding-destination";

function FindingNote({ id, children }: { id: string; children: ReactNode }) {
	return (
		<div
			id={id}
			tabIndex={-1}
			data-agent-hidden
			className="my-2 flex min-w-0 scroll-mt-24 items-start gap-2 rounded-md border-s-2 border-brand bg-card p-3 text-start font-sans text-sm leading-5 font-normal wrap-anywhere whitespace-normal text-card-foreground focus-visible:ring-2 focus-visible:ring-ring"
		>
			<HephaestusMark label="Hephaestus" className="mt-0.5" />
			<div className="grid min-w-0 gap-1">{children}</div>
		</div>
	);
}

function Jump({
	anchor,
	id,
	children,
	onNavigate,
}: {
	id: string;
	anchor?: string;
	children: ReactNode;
	onNavigate?: () => void;
}) {
	if (use(PartOnly)) {
		return null;
	}
	const partLink = use(ItemPartLink);
	if (partLink && hasText(anchor)) {
		return (
			<InlineLink render={partLink(anchor)} tone="action">
				{children}
			</InlineLink>
		);
	}

	return (
		<InlineLink href={`#${id}`} tone="prose" onClick={onNavigate}>
			{children}
		</InlineLink>
	);
}

function LineFinding({
	piece,
	line,
	children,
}: {
	piece: EvidenceDiff;
	line: EvidenceLine;
	children: ReactNode;
}) {
	const id = useId();
	const lines = use(ReviewLines);
	const setFindings = lines?.setFindings;
	// Evidence can arrive after the file. Remove the note as soon as its reader loses access.
	useLayoutEffect(() => {
		if (!setFindings) {
			return;
		}
		const note = (
			<FindingNote id={id}>
				{children}
				{piece.omissions.map((text, index) => (
					<p key={index} className="text-xs text-muted-foreground">
						{text}
					</p>
				))}
			</FindingNote>
		);
		setFindings((previous) => [...previous, { id, line, note }]);
		return () => setFindings((previous) => previous.filter((entry) => entry.id !== id));
	}, [id, line, children, setFindings, piece.omissions]);
	const label = (
		<>
			<code dir="ltr" className="text-xs wrap-anywhere">
				{codeCitationLocator(piece)}
			</code>
			{piece.side === "OLD" && <> · {DIFF_SIDE_LABELS.OLD}</>}
		</>
	);
	return (
		<Jump
			id={id}
			anchor={`file:${piece.path}:${piece.side}:${piece.endLine}`}
			onNavigate={lines?.onNavigate}
		>
			{label}
		</Jump>
	);
}

/**
 * What a review says, at the place in the open work that it rests on, with a link to it from here.
 * Where the page does not show that place, the fallback stands here.
 */
export function WorkPlaceNote({
	evidence,
	children,
	fallback,
}: {
	evidence: WorkEvidence;
	children: ReactNode;
	fallback: ReactElement;
}) {
	const id = useId();
	const item = use(ReviewedItem);
	const lines = use(ReviewLines);
	const place = useEvidencePlace(evidence);
	if (place) {
		return (
			<>
				<Jump id={id} anchor={place.anchor}>
					{place.label}
				</Jump>
				{createPortal(<FindingNote id={id}>{children}</FindingNote>, place.element)}
			</>
		);
	}
	const piece = item && lines && changedLines(evidence, item);
	const line = piece && citedLine(lines.changes, piece);
	if (line && (!lines.focus || (lines.focus.line === line && lines.focus.side === piece.side))) {
		return (
			<LineFinding piece={piece} line={line}>
				{children}
			</LineFinding>
		);
	}
	return use(PartOnly) ? null : fallback;
}

/** Render the one occurrence that the server released. Its omissions describe this copy. */
export function EvidenceExcerpt({
	state,
	grouped = false,
	copyQuote,
	children,
}: {
	state: EvidenceState;
	grouped?: boolean;
	copyQuote?: string | null;
	children?: ReactNode;
}) {
	const id = useId();
	const here = use(ReviewedItem);
	const placement = useFindingDestination(state.status === "ready" ? state.piece : undefined, here);
	if (state.status === "loading") {
		return <EvidenceLoading>{children}</EvidenceLoading>;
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
	const lines = use(ReviewLines);
	const onItem = piece.kind !== "QUOTE" && sameItem(here, piece.source);
	const destination = onItem ? placement : undefined;
	if (destination && rendersContent(children)) {
		return (
			<>
				<Jump id={id} anchor={destination.anchor}>
					{destination.label}
				</Jump>
				{createPortal(<FindingNote id={id}>{children}</FindingNote>, destination.element)}
			</>
		);
	}
	if (onItem && lines && piece.kind === "DIFF" && rendersContent(children)) {
		const line = citedLine(lines.changes, piece);
		if (lines.focus && (lines.focus.line !== line || lines.focus.side !== piece.side)) {
			return null;
		}
		if (line) {
			return (
				<LineFinding piece={piece} line={line}>
					{children}
				</LineFinding>
			);
		}
	}
	// An isolated part takes only findings that matched its mounted content.
	if (use(PartOnly)) {
		return null;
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
					{!onItem && !grouped && piece.kind !== "HEADER" && (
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
				{!onItem && hasText(copyQuote) && (
					<CopyButton value={copyQuote} aria-label="Copy passage" />
				)}
				{observed instanceof Date && (
					<span>
						Observed{" "}
						<time
							title={`${formatDate(observed)}, ${formatTime(observed)}`}
							dateTime={observed.toISOString()}
						>
							<RelativeTime value={observed} tooltip={false} />
						</time>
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
