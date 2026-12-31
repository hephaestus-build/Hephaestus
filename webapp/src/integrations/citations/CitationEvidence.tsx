import { use, type ReactNode } from "react";
import type { EvidenceCitation, ProviderReference } from "@/api/types.gen";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { ItemReference } from "@/integrations/items/ItemReference";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";
import { LazyEvidenceExcerpt, ReviewedItem, sameItem } from "./evidence-scope";
import { EvidenceReaderContext, type EvidenceLocator } from "./readers";
import { ResultEvidence } from "./ResultEvidence";
import { StoredPassage } from "./StoredPassage";

interface CitationEvidenceProps {
	citations: readonly EvidenceCitation[];
	/** Positions before removing the passages already shown with a problem. */
	originalIndices?: readonly number[];
	reference?: ProviderReference;
	/** Supply only in an open detail for the signed-in developer's own observation. */
	resultId?: string;
	problemId?: string;
	locator?: Extract<EvidenceLocator, { piece: "EXAMPLE" }> | { piece: "QUESTION"; index: number };
	children?: ReactNode;
}

/** A problem keeps its own passage and suggestion together. Unverified quotes can repeat at different locations. */
export function additionalEvidence(
	result: readonly EvidenceCitation[],
	problems: readonly { citations: readonly EvidenceCitation[] }[],
) {
	const shown = new Set(
		problems.flatMap(({ citations }) => citations.map((citation) => JSON.stringify(citation))),
	);
	const citations: EvidenceCitation[] = [];
	const originalIndices: number[] = [];
	for (const [index, citation] of result.entries()) {
		if (!citation.verification || shown.size === 0 || !shown.has(JSON.stringify(citation))) {
			citations.push(citation);
			originalIndices.push(index);
		}
	}
	// A result that cites several passages cannot be attributed to any one line.
	let explanationAt: "result" | "problem" | undefined;
	if (result.length === 1) {
		if (citations.length === 1) {
			explanationAt = "result";
		} else if (problems.length === 1 && problems[0]?.citations.length === 1) {
			explanationAt = "problem";
		}
	}
	return { citations, originalIndices, explanationAt };
}

function groupKey([index, citation]: [number, EvidenceCitation]) {
	const { piece, path, sourcePath, sourceKind, commit } = citation;
	if (piece?.kind === "DIFF" && isAvailableReference(piece.source) && hasText(piece.path)) {
		return JSON.stringify([
			piece.source.origin.provider,
			piece.source.origin.sourceKey,
			piece.source.kind,
			piece.source.id,
			piece.path,
			piece.version ?? commit,
		]);
	}
	if (
		!piece &&
		hasText(path) &&
		hasText(sourcePath) &&
		evidenceSourceDef(sourceKind).locator === "code"
	) {
		return JSON.stringify([sourceKind, sourcePath, path, commit]);
	}
	return index;
}

/** The order of occurrences in the result determines which passage a reader can open. */
export function CitationEvidence({
	citations,
	originalIndices,
	reference,
	resultId,
	problemId,
	locator,
	children,
}: CitationEvidenceProps): ReactNode {
	const scope = use(EvidenceReaderContext);
	const here = use(ReviewedItem);
	if (citations.length === 0) {
		return children ?? null;
	}

	function occurrence([index, citation]: [number, EvidenceCitation], grouped: boolean) {
		const note = index === citations.length - 1 ? children : undefined;
		const position = originalIndices?.[index] ?? index;
		const target =
			locator ??
			(problemId === undefined
				? { piece: "CITATION" as const, index: position }
				: { piece: "PROBLEM" as const, problemId, index: position });
		const own =
			scope !== null &&
			hasText(resultId) &&
			isAvailableReference(reference) &&
			hasText(citation.quote);
		const discussion = own && (
			<ResultEvidence resultId={resultId} locator={{ ...target, discussion: true }} />
		);
		function stored(quote: string | null, omissions: readonly string[] = []) {
			return (
				<div key={index} className="min-w-0">
					<StoredPassage citation={{ ...citation, quote }} reference={reference}>
						{note}
					</StoredPassage>
					{omissions.map((text, i) => (
						<p key={i} className="text-xs text-muted-foreground">
							{text}
						</p>
					))}
				</div>
			);
		}
		const { piece } = citation;
		if (piece?.kind === "QUOTE") {
			return stored(piece.quote, piece.omissions);
		}
		if (piece) {
			return (
				<LazyEvidenceExcerpt
					grouped={grouped}
					copyQuote={citation.quote}
					key={index}
					state={{ status: "ready", piece }}
					discussion={discussion}
				>
					{note}
				</LazyEvidenceExcerpt>
			);
		}
		if (!own) {
			return stored(citation.quote);
		}
		const { Reader, workspaceSlug, reader } = scope;
		return (
			<Reader
				key={JSON.stringify([workspaceSlug, reader, resultId, target])}
				workspaceSlug={workspaceSlug}
				reader={reader}
				request={{ resultId, locator: target }}
			>
				{(state) =>
					state.status === "ready" && state.piece.kind === "QUOTE" ? (
						stored(state.piece.quote, state.piece.omissions)
					) : (
						<LazyEvidenceExcerpt
							state={
								state.status === "ready" && state.piece.kind === "SECTION"
									? { status: "ready", piece: { kind: "UNAVAILABLE" } }
									: state
							}
							discussion={discussion}
						>
							{note}
						</LazyEvidenceExcerpt>
					)
				}
			</Reader>
		);
	}
	const groups = new Map<string | number, [number, EvidenceCitation][]>();
	for (const entry of citations.entries()) {
		const key = groupKey(entry);
		const group = groups.get(key);
		if (group) {
			group.push(entry);
		} else {
			groups.set(key, [entry]);
		}
	}
	return (
		<div className="grid min-w-0 grid-cols-1 gap-2">
			{[...groups.values()].map((group) => {
				const first = group[0];
				if (!first) {
					return null;
				}
				if (group.length === 1) {
					return occurrence(first, false);
				}
				const [index, { piece, path }] = first;
				const file = piece?.kind === "DIFF" ? piece.path : path;
				if (!piece) {
					return (
						<div
							key={index}
							role="group"
							aria-label={file ?? undefined}
							className="grid min-w-0 grid-cols-1 gap-1"
						>
							{group.map((entry) => occurrence(entry, true))}
						</div>
					);
				}
				return (
					<div
						role="group"
						key={index}
						aria-label={file ?? undefined}
						className="grid min-w-0 grid-cols-1 divide-y overflow-hidden rounded-lg border"
					>
						{piece.kind === "DIFF" && !sameItem(here, piece.source) && (
							<div className="p-3">
								<ItemReference to={piece.source} level="placed" />
							</div>
						)}
						{group.map((entry) => occurrence(entry, true))}
					</div>
				);
			})}
		</div>
	);
}
