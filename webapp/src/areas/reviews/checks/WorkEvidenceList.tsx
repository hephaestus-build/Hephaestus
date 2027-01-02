import type { WorkEvidence } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";

import { countOf } from "./check-answer";
import { placeOf } from "./review-answers";

const PIECE = { one: "piece of the work", many: "pieces of the work" };

export interface WorkEvidenceListProps {
	evidence: readonly WorkEvidence[];
	/** The accessible name of the list: what the evidence is for. */
	label: string;
	/** The place that the list stands under. An entry at that very place does not name it again. */
	within?: string;
}

/**
 * The places that a Check or a Finding rests on, each with its words, and what the review looked for
 * without finding it. Words from work that the reader cannot open stay closed, and the entry says so.
 */
export function WorkEvidenceList({ evidence, label, within }: WorkEvidenceListProps) {
	return (
		<ul aria-label={label} className="grid min-w-0 gap-3 text-sm">
			{evidence.map((entry, index) => (
				<li key={index} className="grid min-w-0 gap-1">
					<Entry entry={entry} within={within} />
				</li>
			))}
		</ul>
	);
}

function Entry({ entry, within }: { entry: WorkEvidence; within?: string }) {
	if (!entry.open) {
		return (
			<p className="text-muted-foreground">
				This rests on work that you can’t open, so its words are hidden.
			</p>
		);
	}
	if (entry.kind === "SEARCH" && entry.searchedFor === undefined) {
		return (
			<p>
				{entry.searchedCount === undefined
					? "Read the whole list."
					: `Read the whole list: ${countOf(entry.searchedCount, PIECE)}.`}
			</p>
		);
	}
	if (entry.kind === "SEARCH") {
		return (
			<p>
				Looked for <q className="wrap-anywhere">{entry.searchedFor}</q>
				{entry.searchedCount !== undefined && ` in ${countOf(entry.searchedCount, PIECE)}`} and
				found nothing.
			</p>
		);
	}
	const place = placeOf(entry);
	const named = place !== within;
	return (
		<>
			{(named || entry.url !== undefined) && (
				<p className="text-xs text-muted-foreground">
					{named && <span className="wrap-anywhere">{place}</span>}
					{named && entry.url !== undefined && " · "}
					{entry.url !== undefined && (
						<InlineLink href={entry.url} external>
							Open the work
						</InlineLink>
					)}
				</p>
			)}
			{entry.quote === undefined ? (
				<p className="text-muted-foreground">
					{/* Only a quote has lines. A place without lines can also have had no quote from the start. */}
					{entry.startLine === undefined
						? "No words are quoted here."
						: "The quoted words were removed."}
				</p>
			) : (
				<blockquote
					data-agent-hidden
					dir="auto"
					className="border-s-2 ps-3 wrap-anywhere whitespace-pre-wrap"
				>
					{entry.quote}
				</blockquote>
			)}
		</>
	);
}
