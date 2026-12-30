import { useId } from "react";

import { useEvidenceGlyph } from "@/areas/reviews/vocabulary/evidence-origin";
import { EvidenceQuote } from "@/areas/reviews/vocabulary/EvidenceQuote";
import {
	DIFF_SIDE_LABELS,
	evidenceSourceDef,
} from "@/components/practice-vocabulary/evidence-source-defs";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockFooter,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { DotSeparator } from "@/components/ui/separator";
import { hasText } from "@/lib/text";

import { type EvidenceLocation, evidenceLineRangeLabel, splitPath } from "./evidence";

interface EvidenceFileBlockProps {
	location: EvidenceLocation;
}

// Non-code locators point into serialized runner input, not coordinates in the source app.
// A quoted passage can hold another person's comment or a token that the work committed, so the
// page tools never read one (ADR 0170 decision 4). Not `data-agent-secret`: UI SDK still reads a
// secret region's text into the row of a nearby control. The file name and copy buttons stay readable.
export function EvidenceFileBlock({ location }: EvidenceFileBlockProps) {
	const titleId = useId();
	const source = evidenceSourceDef(location.sourceKind);
	const locatedByLine = source.locator === "code" && hasText(location.path);
	const { directory, fileName } = splitPath(location.path ?? "");
	const { side, snippet } = location;
	const lineRange = locatedByLine ? evidenceLineRangeLabel(location) : undefined;
	const sideLabel = side === undefined ? undefined : DIFF_SIDE_LABELS[side];
	const SourceIcon = useEvidenceGlyph(source);

	if (source.locator === "object") {
		return (
			<figure aria-labelledby={titleId} className="min-w-0 space-y-2">
				<figcaption id={titleId} className="flex items-center gap-1.5 text-sm font-medium">
					<SourceIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
					{source.label}
				</figcaption>
				{snippet !== undefined && <EvidenceQuote quote={snippet} />}
				{hasText(location.commit) && (
					<p className="text-sm break-all">
						Commit <code>{location.commit}</code>
					</p>
				)}
			</figure>
		);
	}

	return (
		<CodeBlock size="sm" role="figure" aria-labelledby={titleId}>
			<CodeBlockHeader>
				<CodeBlockTitle id={titleId} className="flex items-center">
					<SourceIcon className="shrink-0 text-muted-foreground" aria-hidden />
					{locatedByLine ? (
						<span className="flex min-w-0 font-mono" title={location.path}>
							{/* The directory gives way first; at the reflow width the file name alone must fit. */}
							{hasText(directory) && (
								<span className="hidden truncate font-normal text-muted-foreground sm:inline">
									{directory}
								</span>
							)}
							<span className="min-w-0 truncate sm:shrink-0">{fileName}</span>
						</span>
					) : (
						<span className="min-w-0 truncate">{source.label}</span>
					)}
				</CodeBlockTitle>
				{(lineRange !== undefined || sideLabel !== undefined) && (
					<span className="flex shrink-0 items-center">
						{lineRange !== undefined && <span className="font-mono">{lineRange}</span>}
						{lineRange !== undefined && sideLabel !== undefined && <DotSeparator inline />}
						{sideLabel}
					</span>
				)}
				{snippet !== undefined && (
					<CodeBlockActions>
						<CopyButton
							value={snippet}
							aria-label={locatedByLine ? `Copy passage from ${fileName}` : "Copy passage"}
						/>
					</CodeBlockActions>
				)}
			</CodeBlockHeader>
			{snippet !== undefined && (
				<CodeBlockContent
					data-agent-hidden
					className="max-h-36"
					lineNumbers={locatedByLine && location.startLine !== undefined}
					startLine={location.startLine}
				>
					{snippet}
				</CodeBlockContent>
			)}
			{hasText(location.commit) && (
				<CodeBlockFooter>
					<p className="min-w-0 break-all">
						Commit <code>{location.commit}</code>
					</p>
				</CodeBlockFooter>
			)}
		</CodeBlock>
	);
}
