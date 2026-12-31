import type { ReactNode } from "react";
import type { EvidenceCitation, Place, ProviderReference, TrialCitation } from "@/api/types.gen";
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
import { useWorkGlyph } from "@/integrations/artwork";
import { byProvider } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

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

/** The commit that a passage of code names. A stored key of the server means nothing to a reader. */
function citedCommit(citation: Passage) {
	const revision = "commit" in citation ? citation.commit : undefined;
	return hasText(revision) && /^(?:[a-f0-9]{40}|[a-f0-9]{64})$/iu.test(revision)
		? revision
		: undefined;
}

/** A passage as the review stored it, without a read of the work. */
export function StoredPassage({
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
	const commit = code ? citedCommit(citation) : undefined;
	const file = code && hasText(path) ? path.split("/").at(-1) : undefined;
	let location;
	if (code && hasText(path)) {
		location =
			startLine == null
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
						{hasText(quote) ? commit.slice(0, 7) : commit}
					</code>
					{hasText(quote) && <CopyButton value={commit} aria-label="Copy cited commit hash" />}
				</p>
			)}
			{rendersContent(children) && <div className="border-t p-3">{children}</div>}
		</CodeBlock>
	);
}
