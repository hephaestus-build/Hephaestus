import type { EvidenceCitation, ItemRef } from "@/api/types.gen";
import {
	citationLocation,
	citationSide,
	ResultEvidence,
} from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { quoteFacts, type ReviewCasePlace } from "@/areas/reviews/review-page/review-case-model";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockLine,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { itemKindIcon, itemKindLabel } from "@/lib/item-kinds";

import { hasText } from "@/lib/text";

interface ReviewEvidenceSlotProps {
	work: ItemRef;
	citations: EvidenceCitation[];
	summary: string | null;
	reason?: string | null;
	hidden?: boolean;
	anchors?: { elementId: string; label: string | null }[];
	placeFacts?: ReviewCasePlace[];
	met?: boolean;
}

/** Shows the retained evidence in the form that its source supports. */
export function ReviewEvidenceSlot({
	work,
	citations,
	summary,
	reason,
	hidden,
	anchors,
	placeFacts,
	met,
}: ReviewEvidenceSlotProps) {
	if (hidden === true) {
		return <p className="text-muted-foreground">The quoted evidence is unavailable to you.</p>;
	}
	const code = citations.filter(isNumberedPassage);
	const quoted = citations.filter(
		(citation) => !isNumberedPassage(citation) && citation.quote !== null,
	);
	const unread = citations.filter(({ quote }) => quote === null);
	const Icon = itemKindIcon(work.kind);
	return (
		<div className="min-w-0 space-y-3">
			<p className="flex items-center gap-2 text-muted-foreground">
				<Icon aria-hidden className="size-4" />
				{itemKindLabel(work.kind, 1, work.provider)}
			</p>
			{anchors?.some(({ label }) => hasText(label)) === true && (
				<ul aria-label="Places in the work" className="space-y-2">
					{anchors.flatMap(({ elementId, label }) =>
						hasText(label)
							? [
									<li
										key={elementId}
										className="rounded-md border border-brand/40 bg-marked/20 p-3"
									>
										{label}
									</li>,
								]
							: [],
					)}
				</ul>
			)}
			{citations.length === 0 && (
				<div className="space-y-2 rounded-md border p-4">
					{summary !== null && <p className="font-medium">{summary}</p>}
					<p className="text-muted-foreground">
						{reason ?? (met === true ? null : "No passage was quoted for this result.")}
					</p>
				</div>
			)}
			{code.map((citation, index) => (
				<CodePassage
					key={`${citation.path}:${citation.startLine}:${index}`}
					citation={citation}
					context={retainedContext(citation, placeFacts)?.context}
				/>
			))}
			{quoted.length > 0 && (
				<ol aria-label="Recorded passages" className="space-y-3">
					{quoted.map((citation, index) => (
						<li
							key={`${citation.sourceKind}:${citation.path ?? ""}:${index}`}
							className="space-y-1"
						>
							<p className="text-sm font-medium">
								{hasText(citation.path)
									? citation.path
									: evidenceSourceDef(citation.sourceKind).label}
							</p>
							<MarkedPassage citation={citation} place={retainedContext(citation, placeFacts)} />
						</li>
					))}
				</ol>
			)}

			{unread.length > 0 && <ResultEvidence citations={unread} />}
		</div>
	);
}

// A location can recur in an earlier revision. Never mark a different passage at those coordinates.
function retainedContext(citation: EvidenceCitation, places?: ReviewCasePlace[]) {
	const place = quoteFacts(places, citation);
	if (
		!place?.context ||
		citation.quote === null ||
		citation.quote === "" ||
		place.quote !== citation.quote
	) {
		return;
	}
	const offset = place.line - place.context.startLine;
	const length = place.endLine - place.line + 1;
	if (offset < 0 || length < 1 || offset + length > place.context.lines.length) {
		return;
	}
	if (
		place.context.lines.slice(offset, offset + length).join("\n") !==
		citation.quote.replace(/\n$/u, "")
	) {
		return;
	}
	return place;
}

function MarkedPassage({
	citation,
	place,
}: {
	citation: EvidenceCitation;
	place?: ReviewCasePlace;
}) {
	if (!place?.context) {
		return (
			<blockquote className="rounded-e-md border-s-2 border-brand bg-marked/20 p-3 wrap-anywhere whitespace-pre-wrap">
				{citation.quote}
			</blockquote>
		);
	}
	const { lines, startLine } = place.context;
	return (
		<blockquote className="space-y-2 rounded-md border p-4 leading-relaxed wrap-anywhere whitespace-pre-wrap">
			{lines.map((text, index) => {
				const line = startLine + index;
				return line >= place.line && line <= place.endLine ? (
					<mark
						key={line}
						className="block border-s-2 border-brand bg-marked/30 ps-3 text-foreground"
					>
						{text}
					</mark>
				) : (
					<p key={line} className="ps-3 text-muted-foreground">
						{text}
					</p>
				);
			})}
		</blockquote>
	);
}

type NumberedPassage = EvidenceCitation & { path: string; quote: string; startLine: number };

function isNumberedPassage(citation: EvidenceCitation): citation is NumberedPassage {
	return (
		citationLocation(citation) !== undefined &&
		citation.path !== null &&
		citation.startLine !== null &&
		citation.quote !== null
	);
}

function CodePassage({
	citation,
	context,
}: {
	citation: NumberedPassage;
	context?: ReviewCasePlace["context"];
}) {
	const { path, quote, startLine, endLine } = citation;
	const quoted = quote.replace(/\n$/u, "").split("\n");
	const lastQuoted = endLine ?? startLine + quoted.length - 1;
	const numbered = startLine + quoted.length - 1 === lastQuoted;
	const start = context?.startLine ?? startLine;
	const lines = context?.lines ?? quoted;
	const side = citationSide(citation);
	return (
		<CodeBlock>
			<CodeBlockHeader>
				<CodeBlockTitle>
					{path} · {side ?? "Quoted lines"}
				</CodeBlockTitle>
				<CodeBlockActions>
					<CopyButton value={quote} aria-label="Copy quoted lines" />
				</CodeBlockActions>
			</CodeBlockHeader>
			<CodeBlockContent
				lineNumbers={numbered}
				startLine={start}
				aria-label={citationLocation(citation)}
				className="overflow-x-auto"
			>
				{lines.map((line, index) => {
					const lineNumber = start + index;
					return (
						<CodeBlockLine
							key={lineNumber}
							variant={
								lineNumber >= startLine && lineNumber <= lastQuoted ? "highlighted" : undefined
							}
							className="wrap-anywhere whitespace-pre-wrap"
						>
							{line}
						</CodeBlockLine>
					);
				})}
			</CodeBlockContent>
		</CodeBlock>
	);
}
