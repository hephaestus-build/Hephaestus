import type { EvidencePiece, VisibleReference } from "@/api/types.gen";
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
		target.passage.includes(piece.quote) &&
		target.passage.indexOf(piece.quote) === target.passage.lastIndexOf(piece.quote) &&
		(target.documentText === undefined ||
			target.documentText.indexOf(piece.quote) === target.documentText.lastIndexOf(piece.quote))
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
	let anchor: string | undefined;
	if (entry.kind === "sticky" && hasText(entry.id.trim())) {
		anchor = `sticky:${entry.id}`;
	} else if (hasText(target.section.id)) {
		anchor = `section:${target.section.id}`;
	}
	return { label: target.section.title ?? "View section", anchor };
}

export function useFindingDestination(piece: EvidencePiece | undefined, item?: VisibleReference) {
	const mounted = useCitableParts();
	if (!mounted || !item || !piece) {
		return;
	}
	const matches = mounted.parts.flatMap(({ part, element }) => {
		const match = locate(piece, item, mounted.revision, part);
		return match ? [{ element, ...match }] : [];
	});
	return matches.length === 1 ? matches[0] : undefined;
}
