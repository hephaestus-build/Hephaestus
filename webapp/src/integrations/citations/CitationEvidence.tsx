import { use, type ReactNode } from "react";
import type { Place, EvidenceCitation, ProviderReference, TrialCitation } from "@/api/types.gen";
import {
	codeCitationLocator,
	DIFF_SIDE_LABELS,
	evidenceSourceDef,
} from "@/components/practice-vocabulary/evidence-source-defs";
import {
	CodeBlock,
	CodeBlockHeader,
	CodeBlockContent,
	CodeBlockLine,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { ItemReference } from "@/integrations/items/ItemReference";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";
import { LazyEvidenceExcerpt, ReviewedItem, sameItem } from "./evidence-scope";
import { EvidenceReaderContext, type EvidenceLocator } from "./readers";
import { ResultEvidence } from "./ResultEvidence";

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

export function CitationLocation({
	reference,
	location,
}: {
	reference?: ProviderReference;
	location: string;
}) {
	const File = useWorkGlyph(
		"scm.file",
		isAvailableReference(reference) ? reference.origin.provider : undefined,
	);
	return (
		<span className="inline-flex max-w-full items-baseline gap-1 align-middle">
			<File aria-hidden className="size-3.5 shrink-0 self-center" />
			<code dir="ltr" className="min-w-0 break-all">
				{location}
			</code>
		</span>
	);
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

/** A trial has no stored observation or live evidence reader. */
export function TrialEvidence({ citations }: { citations: readonly TrialCitation[] }) {
	return citations.map((citation, index) => <StoredPassage key={index} citation={citation} />);
}

export function RunEvidence({ place, author }: { place: Place; author?: string }) {
	const { source, path, line, endLine, label, quote, change } = place;
	const sourceKind = source ?? "";
	const def = evidenceSourceDef(sourceKind);
	const location =
		def.locator === "code" && path !== undefined && line !== undefined
			? codeCitationLocator({ path, startLine: line, endLine })
			: (label ?? path ?? def.label);
	const changed =
		change === "added" || change === "removed" || change === "unchanged" ? change : undefined;
	const caption = [
		location,
		changed && { added: "Added", removed: "Removed", unchanged: "Unchanged" }[changed],
		author !== undefined && `Written by ${author}`,
	]
		.filter(Boolean)
		.join(" · ");
	return (
		<StoredPassage
			citation={{
				sourceKind,
				path: path ?? null,
				startLine: line ?? null,
				endLine: endLine ?? null,
				quote: quote ?? null,
			}}
			caption={caption}
			change={changed}
		/>
	);
}

type Passage =
	| (Pick<EvidenceCitation, "sourceKind" | "path" | "startLine" | "endLine" | "quote"> &
			Partial<Pick<EvidenceCitation, "commit" | "side">>)
	| TrialCitation;

function PassageIcon({
	citation,
	reference,
}: {
	citation: Passage;
	reference?: ProviderReference;
}) {
	const source = "sourceKind" in citation ? evidenceSourceDef(citation.sourceKind) : undefined;
	const kind = source?.workKind;
	const provider =
		isAvailableReference(reference) &&
		kind !== undefined &&
		reference.kind.split(".")[0] === kind.split(".")[0]
			? reference.origin.provider
			: undefined;
	const Glyph = useWorkGlyph(kind ?? "", provider);
	const Icon = provider === undefined && source ? source.icon : Glyph;
	const tool = provider === undefined ? undefined : byProvider.get(provider);
	return (
		<>
			{tool && <tool.mark aria-hidden className="size-4 shrink-0" />}
			<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
		</>
	);
}

function StoredPassage({
	caption,
	change,
	citation,
	reference,
	children,
}: {
	citation: Passage;
	caption?: string;
	change?: "added" | "removed" | "unchanged";
	reference?: ProviderReference;
	children?: ReactNode;
}) {
	const source = "sourceKind" in citation ? evidenceSourceDef(citation.sourceKind) : undefined;
	const code = source === undefined || source.locator === "code";
	const { path, startLine, endLine, quote } = citation;
	const commit = "commit" in citation ? citation.commit : undefined;
	const file = code && hasText(path) ? path.split("/").at(-1) : undefined;
	let location;
	if (code && hasText(path)) {
		location =
			startLine === null
				? path
				: codeCitationLocator({ path, startLine, endLine: endLine ?? undefined });
	}
	const side =
		code && "side" in citation && (citation.side === "NEW" || citation.side === "OLD")
			? citation.side
			: undefined;
	const label = "source" in citation ? citation.source : source?.label;
	const title = location ?? (code ? "Location not recorded" : label);
	const display = caption ?? title;
	const variant = change === "added" || change === "removed" ? change : "highlighted";
	return (
		<CodeBlock size="sm" role="figure" aria-label={display}>
			<CodeBlockHeader>
				<PassageIcon citation={citation} reference={reference} />
				<span className="min-w-0 flex-1 wrap-anywhere text-foreground">
					{"source" in citation && <>{label} · </>}
					{code ? <code dir="ltr">{display}</code> : <span className="font-medium">{display}</span>}
				</span>
				{side && <span>{DIFF_SIDE_LABELS[side]}</span>}
				{hasText(quote) && (
					<CopyButton
						value={quote}
						aria-label={hasText(file) ? `Copy passage from ${file}` : "Copy passage"}
					/>
				)}
			</CodeBlockHeader>
			{!hasText(quote) && (
				<p className="p-3 text-muted-foreground">
					{location === undefined
						? "Not quoted. The passage was withheld."
						: "Not quoted. The passage was withheld, so only its location was kept."}
				</p>
			)}
			{hasText(quote) && code && (
				<CodeBlockContent
					data-agent-hidden
					className="max-h-60"
					lineNumbers={location !== undefined && startLine !== null}
					startLine={startLine ?? undefined}
				>
					{quote
						.replace(/\n$/u, "")
						.split(/\r?\n/u)
						.map((text, index) => (
							<CodeBlockLine key={index} variant={variant}>
								{text}
							</CodeBlockLine>
						))}
				</CodeBlockContent>
			)}
			{hasText(quote) && !code && (
				<blockquote data-agent-hidden dir="auto" className="p-3 wrap-anywhere whitespace-pre-wrap">
					<mark className="bg-brand/10 text-inherit">{quote}</mark>
				</blockquote>
			)}
			{hasText(commit) && (
				<p className="flex items-center gap-1 border-t px-3 py-1 text-xs text-muted-foreground">
					Commit
					<code dir="ltr" className="min-w-0 wrap-anywhere">
						{hasText(quote) && /^(?:[a-f0-9]{40}|[a-f0-9]{64})$/iu.test(commit)
							? commit.slice(0, 7)
							: commit}
					</code>
					{hasText(quote) && <CopyButton value={commit} aria-label="Copy cited commit hash" />}
				</p>
			)}
			{rendersContent(children) && <div className="border-t p-3">{children}</div>}
		</CodeBlock>
	);
}
