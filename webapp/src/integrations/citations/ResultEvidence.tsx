import { ArrowRightIcon } from "lucide-react";
import { use, Suspense, type ReactElement, type ReactNode } from "react";
import type { EvidencePiece, ProviderReference } from "@/api/types.gen";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { LoadingRegion } from "@/components/ui/loading-region";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refKey } from "@/integrations/items/ladder";
import { isAvailableReference, type Visible } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { LazyEvidenceExcerpt, Unavailable } from "./evidence-scope";
import {
	BoardEvidenceReaderContext,
	EvidenceReaderContext,
	type BoardResultEvidenceProps,
	type EvidenceLocator,
	type EvidenceState,
	type ResultEvidenceProps,
} from "./readers";
import { reviewedLineDiff } from "./reviewed-line";

function Disclosure({ label, children }: { label: string; children: ReactElement }) {
	return (
		<div className="min-w-0" data-agent-hidden>
			<Collapsible>
				<CollapsibleSummary>{label}</CollapsibleSummary>
				<CollapsibleContent>
					{({ open }) =>
						open && (
							<Suspense
								fallback={
									<LoadingRegion label="Loading evidence…">
										<span>Loading evidence…</span>
									</LoadingRegion>
								}
							>
								{children}
							</Suspense>
						)
					}
				</CollapsibleContent>
			</Collapsible>
		</div>
	);
}

function labelFor(locator: EvidenceLocator) {
	if ("discussion" in locator && locator.discussion === true) {
		return "Show discussion";
	}
	switch (locator.piece) {
		case "PROBLEM":
		case "CITATION": {
			return `Show context for citation ${formatNumber(locator.index + 1)}`;
		}
		case "QUESTION": {
			return `Show context for question ${formatNumber(locator.index + 1)}`;
		}
		case "EXAMPLE": {
			return "Show example in context";
		}
		case "HEADER": {
			return "Show work details";
		}
		case "COMMENT": {
			return "Show feedback text";
		}
	}
}

const unavailable: EvidenceState = { status: "ready", piece: { kind: "UNAVAILABLE" } };

/** Reads a released header or posted comment only while the result is in view. */
export function ResultExcerpt({
	resultId,
	piece,
}: {
	resultId: string;
	piece: "HEADER" | "COMMENT";
}) {
	const scope = use(EvidenceReaderContext);
	if (!scope) {
		return null;
	}
	const { workspaceSlug, reader, Reader } = scope;
	return (
		<Reader
			key={JSON.stringify([workspaceSlug, reader, resultId, piece])}
			workspaceSlug={workspaceSlug}
			reader={reader}
			request={{ resultId, locator: { piece } }}
		>
			{(state) => (
				<LazyEvidenceExcerpt
					state={state.status === "ready" && state.piece.kind !== piece ? unavailable : state}
				/>
			)}
		</Reader>
	);
}

/** Place beside a citation on the signed-in developer’s own result. Opening it checks access again. */
export function ResultEvidence({ resultId, locator }: ResultEvidenceProps) {
	const scope = use(EvidenceReaderContext);
	if (!scope) {
		return null;
	}
	const { workspaceSlug, reader, Reader } = scope;
	if (locator.piece === "HEADER" || locator.piece === "COMMENT") {
		return (
			<Disclosure
				key={JSON.stringify([workspaceSlug, reader, resultId, locator])}
				label={labelFor(locator)}
			>
				<ResultExcerpt resultId={resultId} piece={locator.piece} />
			</Disclosure>
		);
	}
	const discussion = locator.discussion !== true && (
		<ResultEvidence resultId={resultId} locator={{ ...locator, discussion: true }} />
	);
	return (
		<Disclosure
			key={JSON.stringify([workspaceSlug, reader, resultId, locator])}
			label={labelFor(locator)}
		>
			<Reader workspaceSlug={workspaceSlug} reader={reader} request={{ resultId, locator }}>
				{(state) => (
					<LazyEvidenceExcerpt
						state={state.status === "ready" && state.piece.kind === "SECTION" ? unavailable : state}
						discussion={discussion}
					/>
				)}
			</Reader>
		</Disclosure>
	);
}

/** The editor supplies its own session. A workspace read cannot open a board selection. */
export function BoardResultEvidence({
	boardKey,
	reviewId,
	resultId,
	index,
}: BoardResultEvidenceProps) {
	const scope = use(BoardEvidenceReaderContext);
	if (!scope) {
		return null;
	}
	const { workspaceSlug, reader, auth, Reader } = scope;
	return (
		<Disclosure
			key={JSON.stringify([workspaceSlug, reader, boardKey, reviewId, resultId, index])}
			label={`Show board selection ${formatNumber(index + 1)}`}
		>
			<Reader
				workspaceSlug={workspaceSlug}
				reader={reader}
				auth={auth}
				request={{ boardKey, reviewId, resultId, index }}
			>
				{(state) => (
					<LazyEvidenceExcerpt
						state={state.status === "ready" && state.piece.kind !== "SECTION" ? unavailable : state}
					/>
				)}
			</Reader>
		</Disclosure>
	);
}

interface ReviewedOccurrence {
	request: ResultEvidenceProps;
	version: string;
	/** The observation date and outcome, as read by this member. */
	label: ReactNode;
}

/** The caller supplies one linked problem and its later review, each with a single cited place. */
export function ReviewedPassages({
	item,
	earlier,
	later,
}: {
	item: ProviderReference;
	earlier: ReviewedOccurrence;
	later: ReviewedOccurrence;
}) {
	const scope = use(EvidenceReaderContext);
	if (
		!scope ||
		!isAvailableReference(item) ||
		!hasText(earlier.version) ||
		!hasText(later.version) ||
		earlier.request.resultId === later.request.resultId
	) {
		return null;
	}
	const { workspaceSlug, reader, Reader } = scope;
	return (
		<Disclosure
			key={JSON.stringify([
				workspaceSlug,
				reader,
				earlier.request,
				earlier.version,
				later.request,
				later.version,
			])}
			label="Compare reviewed passages"
		>
			<Reader workspaceSlug={workspaceSlug} reader={reader} request={earlier.request}>
				{(first) => (
					<Reader workspaceSlug={workspaceSlug} reader={reader} request={later.request}>
						{(second) => renderPassages(item, earlier, later, first, second)}
					</Reader>
				)}
			</Reader>
		</Disclosure>
	);
}

function renderPassages(
	item: Visible,
	earlier: ReviewedOccurrence,
	later: ReviewedOccurrence,
	first: EvidenceState,
	second: EvidenceState,
) {
	if (first.status !== "ready") {
		return <LazyEvidenceExcerpt state={first} />;
	}
	if (second.status !== "ready") {
		return <LazyEvidenceExcerpt state={second} />;
	}
	if (
		!matchesVersion(first.piece, earlier.version, item) ||
		!matchesVersion(second.piece, later.version, item)
	) {
		return <Unavailable />;
	}
	const diff = reviewedLineDiff(first.piece, second.piece);
	return diff ? (
		<div className="grid min-w-0 gap-2 text-sm">
			<div className="flex flex-wrap items-center gap-2">
				{earlier.label}
				<ArrowRightIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
				{later.label}
			</div>
			<ItemReference to={item} level="evidence" facts={{ evidence: diff }} />
		</div>
	) : (
		<div className="@container">
			<div className="grid min-w-0 gap-4 @2xl:grid-cols-2">
				<div className="grid min-w-0 content-start gap-2">
					{earlier.label}
					<LazyEvidenceExcerpt state={first} />
				</div>
				<div className="grid min-w-0 content-start gap-2">
					{later.label}
					<LazyEvidenceExcerpt state={second} />
				</div>
			</div>
		</div>
	);
}

// A quote-only reply does not identify a version. Board evidence requires the editor's session.
function matchesVersion(piece: EvidencePiece, version: string, item: Visible) {
	return (
		(piece.kind === "DIFF" ||
			piece.kind === "PASSAGE" ||
			piece.kind === "MESSAGE" ||
			piece.kind === "THREAD") &&
		piece.version === version &&
		isAvailableReference(piece.source) &&
		refKey(piece.source) === refKey(item)
	);
}
