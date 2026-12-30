import { use, type ReactNode } from "react";
import type {
	EvidenceCitation,
	EvidencePiece,
	ProviderReference,
	TrialCitation,
} from "@/api/types.gen";
import {
	codeCitationLocator,
	DIFF_SIDE_LABELS,
	evidenceSourceDef,
} from "@/components/practice-vocabulary/evidence-source-defs";
import { CopyButton } from "@/components/ui/copy-button";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";
import { EvidenceExcerpt } from "./EvidenceFrame";
import { EvidenceReaderContext, type EvidenceLocator } from "./readers";
import { ResultEvidence } from "./ResultEvidence";

type Citation = EvidenceCitation & { piece?: EvidencePiece | null };

interface CitationEvidenceProps {
	citations: readonly Citation[];
	reference?: ProviderReference;
	/** Supply only in an open detail for the signed-in developer's own observation. */
	resultId?: string;
	problemId?: string;
	locator?: Extract<EvidenceLocator, { piece: "EXAMPLE" }> | { piece: "QUESTION"; index: number };
	children?: ReactNode;
}

/** The order of occurrences in the result determines which passage a reader can open. */
export function CitationEvidence({
	citations,
	reference,
	resultId,
	problemId,
	locator,
	children,
}: CitationEvidenceProps): ReactNode {
	const scope = use(EvidenceReaderContext);
	if (citations.length === 0) {
		return children ?? null;
	}
	return (
		<div className="grid min-w-0 grid-cols-1 gap-2">
			{citations.map((citation, index) => {
				const note = index === citations.length - 1 ? children : undefined;
				const target =
					locator ??
					(problemId === undefined
						? { piece: "CITATION" as const, index }
						: { piece: "PROBLEM" as const, problemId, index });
				const own =
					scope !== null &&
					hasText(resultId) &&
					isAvailableReference(reference) &&
					hasText(citation.quote);
				const discussion = own && (
					<ResultEvidence resultId={resultId} locator={{ ...target, discussion: true }} />
				);
				const fallback = (
					<StoredPassage citation={citation} reference={reference}>
						{note}
					</StoredPassage>
				);
				const { piece } = citation;
				if (piece && piece.kind !== "QUOTE") {
					return (
						<EvidenceExcerpt key={index} state={{ status: "ready", piece }} discussion={discussion}>
							{note}
						</EvidenceExcerpt>
					);
				}
				if (!own) {
					return (
						<div key={index} className="min-w-0">
							{fallback}
						</div>
					);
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
								<>
									{fallback}
									{state.piece.omissions.map((text, i) => (
										<p key={i} className="text-xs text-muted-foreground">
											{text}
										</p>
									))}
								</>
							) : (
								<EvidenceExcerpt
									state={
										state.status === "ready" && state.piece.kind === "SECTION"
											? { status: "ready", piece: { kind: "UNAVAILABLE" } }
											: state
									}
									discussion={discussion}
								>
									{note}
								</EvidenceExcerpt>
							)
						}
					</Reader>
				);
			})}
		</div>
	);
}

/** A trial has no stored observation or live evidence reader. */
export function TrialEvidence({ citations }: { citations: readonly TrialCitation[] }) {
	return citations.map((citation, index) => <StoredPassage key={index} citation={citation} />);
}

function StoredPassage({
	citation,
	reference,
	children,
}: {
	citation: Citation | TrialCitation;
	reference?: ProviderReference;
	children?: ReactNode;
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
	const tool = provider !== undefined ? byProvider.get(provider) : undefined;
	const code = source === undefined || source.locator === "code";
	const { path, startLine, endLine, quote } = citation;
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
	return (
		<figure
			aria-label={title}
			className="min-w-0 overflow-hidden rounded-lg border bg-card text-start text-sm text-foreground"
		>
			<figcaption className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1 border-b bg-muted/50 px-3 py-1.5 text-xs">
				{tool && <tool.mark aria-hidden className="size-4 shrink-0" />}
				<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
				{"source" in citation && <span>{label}</span>}
				{code ? (
					<code dir="ltr" className="min-w-0 flex-1 wrap-anywhere">
						{title}
					</code>
				) : (
					<span className="min-w-0 flex-1 font-medium wrap-anywhere">{label}</span>
				)}
				{side && <span className="text-muted-foreground">{DIFF_SIDE_LABELS[side]}</span>}
				{hasText(quote) && (
					<CopyButton
						value={quote}
						aria-label={hasText(file) ? `Copy passage from ${file}` : "Copy passage"}
					/>
				)}
			</figcaption>
			{!hasText(quote) && (
				<p className="p-3 text-muted-foreground">
					{location !== undefined
						? "Not quoted. The passage was withheld, so only its location was kept."
						: "Not quoted. The passage was withheld."}
				</p>
			)}
			{hasText(quote) && code && (
				<pre
					data-agent-hidden
					dir="ltr"
					className="max-h-60 overflow-auto border-s-2 border-brand bg-muted/50 py-1 text-xs leading-5"
				>
					<code>
						{quote.split(/\r?\n/u).map((text, index) => {
							const line =
								location !== undefined && startLine !== null ? startLine + index : undefined;
							return (
								<span key={index} className="block min-h-5 px-3">
									{line !== undefined && (endLine === null || line <= endLine) && (
										<span
											aria-hidden
											className="me-3 inline-block min-w-6 text-right text-muted-foreground select-none"
										>
											{line}
										</span>
									)}
									{text}
								</span>
							);
						})}
					</code>
				</pre>
			)}
			{hasText(quote) && !code && (
				<blockquote data-agent-hidden dir="auto" className="p-3 wrap-anywhere whitespace-pre-wrap">
					<mark className="bg-brand/10 text-inherit">{quote}</mark>
				</blockquote>
			)}
			{"commit" in citation && hasText(citation.commit) && (
				<p className="border-t px-3 py-2 text-xs break-all text-muted-foreground">
					Commit <code>{citation.commit}</code>
				</p>
			)}
			{rendersContent(children) && <div className="border-t p-3">{children}</div>}
		</figure>
	);
}
