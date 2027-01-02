import type { EvidenceDiff, EvidencePiece, VisibleReference, WorkEvidence } from "@/api/types.gen";
import { type Citable, useCitableParts } from "@/domain/items/ArrivalTarget";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { hasText } from "@/lib/text";

function locate(
	piece: EvidencePiece,
	item: VisibleReference,
	revision: string | undefined,
	target: Citable,
): { label: string; anchor?: string } | undefined {
	function belongs(ref: VisibleReference) {
		return (
			ref.origin.provider === item.origin.provider && ref.origin.sourceKey === item.origin.sourceKey
		);
	}
	if (piece.kind === "MESSAGE" && "messageTs" in target) {
		const turn = piece.turns[piece.selected];
		if (
			turn &&
			isAvailableReference(turn.message) &&
			belongs(turn.message) &&
			turn.message.id === `${item.id}/${target.messageTs}` &&
			hasText(turn.text) &&
			turn.text === target.text
		) {
			return { label: "View message", anchor: `message:${target.messageTs}` };
		}
	}
	if (!hasText(revision)) {
		return;
	}
	if (
		piece.kind === "PASSAGE" &&
		"passage" in target &&
		piece.version === revision &&
		hasText(piece.quote) &&
		holdsOnce(target.passage, piece.quote) &&
		(target.documentText === undefined || holdsOnce(target.documentText, piece.quote))
	) {
		return {
			label: "View passage",
			anchor: hasText(target.heading) ? `passage:${target.heading}` : undefined,
		};
	}
	if (piece.kind !== "SECTION" || !("section" in target) || piece.version !== revision) {
		return;
	}
	const node = piece.nodes.find(
		({ element }) =>
			isAvailableReference(element) && belongs(element) && element.id === piece.selectedId,
	);
	const entry =
		node &&
		target.section.elements.find(
			(candidate) =>
				`${revision}/${candidate.id}` === piece.selectedId && candidate.text === node.text,
		);
	if (!entry || !hasText(entry.text.trim())) {
		return;
	}
	return sectionPlace(target.section, entry);
}

type Section = Extract<Citable, { section: unknown }>["section"];

function sectionPlace({ id, title }: Section, entry: Section["elements"][number]) {
	let anchor: string | undefined;
	if (entry.kind === "sticky" && hasText(entry.id.trim())) {
		anchor = `sticky:${entry.id}`;
	} else if (hasText(id)) {
		anchor = `section:${id}`;
	}
	return { label: title ?? "View section", anchor };
}

/** The place counts only while the page still shows the words that the review quoted. */
function locateEvidence(
	{ partType, partKey, version, quote }: WorkEvidence,
	revision: string | undefined,
	target: Citable,
): { label: string; anchor?: string } | undefined {
	if (!hasText(quote)) {
		return;
	}
	if ("messageTs" in target) {
		return partType === "comment" && partKey === target.messageTs && target.text.includes(quote)
			? { label: "View message", anchor: `message:${target.messageTs}` }
			: undefined;
	}
	if (!hasText(revision) || version !== revision) {
		return;
	}
	if ("section" in target) {
		const entry =
			partType === "node"
				? target.section.elements.find(({ id, text }) => id === partKey && text.includes(quote))
				: undefined;
		return entry && sectionPlace(target.section, entry);
	}
	return partType === "text" &&
		holdsOnce(target.passage, quote) &&
		(target.documentText === undefined || holdsOnce(target.documentText, quote))
		? {
				label: "View passage",
				anchor: hasText(target.heading) ? `passage:${target.heading}` : undefined,
			}
		: undefined;
}

function holdsOnce(text: string, quote: string) {
	const at = text.indexOf(quote);
	return at !== -1 && at === text.lastIndexOf(quote);
}

/** A change names both of its ends, "base..head". The page shows the head. */
function headOf(version: string) {
	return version.split("..").at(-1);
}

const NO_OMISSIONS: string[] = [];

/** The lines of a changed file that the evidence names, as a place in the diff of the item. */
export function changedLines(
	{ partType, partKey, side, startLine, endLine = startLine, version }: WorkEvidence,
	source: VisibleReference,
): EvidenceDiff | undefined {
	if (
		partType !== "changed_file" ||
		partKey === undefined ||
		side === undefined ||
		startLine === undefined ||
		endLine === undefined ||
		version === undefined
	) {
		return undefined;
	}
	return {
		kind: "DIFF",
		source,
		path: partKey,
		side,
		startLine,
		endLine,
		version: headOf(version),
		hunk: "",
		lines: [],
		omissions: NO_OMISSIONS,
	};
}

export function useFindingDestination(piece: EvidencePiece | undefined, item?: VisibleReference) {
	const mounted = useCitableParts();
	if (!mounted || !item || !piece) {
		return;
	}
	return onlyMatch(mounted.parts, (part) => locate(piece, item, mounted.revision, part));
}

export function useEvidencePlace(evidence: WorkEvidence) {
	const mounted = useCitableParts();
	return (
		mounted && onlyMatch(mounted.parts, (part) => locateEvidence(evidence, mounted.revision, part))
	);
}

/** Words that match two parts of the page have no place of their own. */
function onlyMatch(
	parts: NonNullable<ReturnType<typeof useCitableParts>>["parts"],
	match: (part: Citable) => { label: string; anchor?: string } | undefined,
) {
	const matches = parts.flatMap(({ part, element }) => {
		const found = match(part);
		return found ? [{ element, ...found }] : [];
	});
	return matches.length === 1 ? matches[0] : undefined;
}
