import { FileTextIcon } from "lucide-react";
import type { Place, TrialCitation } from "@/api/types.gen";

import {
	CodeBlock,
	CodeBlockHeader,
	CodeBlockContent,
	CodeBlockLine,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { codeCitationLocator, evidenceSourceDef } from "@/domain/evidence/evidence-source-defs";
import { hasText } from "@/lib/text";

/** A trial has no stored check or live evidence reader. */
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
	| {
			sourceKind: string;
			path: string | null;
			startLine: number | null;
			endLine: number | null;
			quote: string | null;
	  }
	| TrialCitation;

/** A passage as the review stored it, without a read of the work. */
export function StoredPassage({
	caption,
	change,
	citation,
}: {
	citation: Passage;
	caption?: string;
	change?: "added" | "removed" | "unchanged";
}) {
	const source = "sourceKind" in citation ? evidenceSourceDef(citation.sourceKind) : undefined;
	const Icon = source?.icon ?? FileTextIcon;
	const code = source === undefined || source.locator === "code";
	const { path, startLine, endLine, quote } = citation;
	const file = code && hasText(path) ? path.split("/").at(-1) : undefined;
	let location;
	if (code && hasText(path)) {
		location =
			startLine == null
				? path
				: codeCitationLocator({ path, startLine, endLine: endLine ?? undefined });
	}
	const label = "source" in citation ? citation.source : source?.label;
	const title = location ?? (code ? "Location not recorded" : label);
	const display = caption ?? title;
	const variant = change === "added" || change === "removed" ? change : "highlighted";
	return (
		<CodeBlock size="sm" role="figure" aria-label={display}>
			<CodeBlockHeader>
				<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
				<span className="min-w-0 flex-1 wrap-anywhere text-foreground">
					{"source" in citation && <>{label} · </>}
					{code ? <code dir="ltr">{display}</code> : <span className="font-medium">{display}</span>}
				</span>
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
		</CodeBlock>
	);
}
