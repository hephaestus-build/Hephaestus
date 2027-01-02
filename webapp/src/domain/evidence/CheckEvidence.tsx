import { ArrowRightIcon } from "lucide-react";
import { use, Suspense, type ReactElement, type ReactNode } from "react";
import type { EvidencePiece, ProviderReference } from "@/api/types.gen";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { LoadingRegion } from "@/components/ui/loading-region";
import { type Visible, refKey } from "@/domain/items/item-reference";
import { ItemReference } from "@/domain/items/ItemReference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { LazyEvidenceExcerpt, Unavailable } from "./evidence-scope";
import {
	EvidenceReaderContext,
	type EvidenceLocator,
	type EvidenceState,
	type CheckEvidenceProps,
} from "./readers";
import { ResultExcerpt, unavailable } from "./ResultExcerpt";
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

/** Place beside a citation on the signed-in developer’s own check. Opening it checks access again. */
export function CheckEvidence({ checkId, locator }: CheckEvidenceProps) {
	const scope = use(EvidenceReaderContext);
	if (!scope) {
		return null;
	}
	const { workspaceSlug, reader, Reader } = scope;
	if (locator.piece === "HEADER" || locator.piece === "COMMENT") {
		return (
			<Disclosure
				key={JSON.stringify([workspaceSlug, reader, checkId, locator])}
				label={labelFor(locator)}
			>
				<ResultExcerpt checkId={checkId} piece={locator.piece} />
			</Disclosure>
		);
	}
	const discussion = locator.discussion !== true && (
		<CheckEvidence checkId={checkId} locator={{ ...locator, discussion: true }} />
	);
	return (
		<Disclosure
			key={JSON.stringify([workspaceSlug, reader, checkId, locator])}
			label={labelFor(locator)}
		>
			<Reader workspaceSlug={workspaceSlug} reader={reader} request={{ checkId, locator }}>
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

interface ReviewedOccurrence {
	request: CheckEvidenceProps;
	version: string;
	/** The check date and outcome, as read by this member. */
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
		earlier.request.checkId === later.request.checkId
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
