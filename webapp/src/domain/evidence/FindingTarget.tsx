import {
	createContext,
	use,
	useState,
	type ReactNode,
	type Dispatch,
	type SetStateAction,
} from "react";
import type { EvidencePiece, VisibleReference } from "@/api/types.gen";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { hasText } from "@/lib/text";

/** One section of a board, with the elements that a review can cite. */
interface CitedSection {
	id?: string;
	title?: string;
	elements: readonly { id: string; kind: string; text: string }[];
}

type Target =
	| { messageTs: string; text: string }
	| { section: CitedSection }
	| { passage: string; heading?: string; documentText?: string };

interface Destination {
	target: Target;
	element: HTMLElement;
}

const Register = createContext<Dispatch<SetStateAction<Destination[]>> | null>(null);
const Locations = createContext<{ destinations: Destination[]; revision?: string } | null>(null);

/** Only mounted content in this item can take the place of a saved excerpt. */
export function FindingTargets({ children, revision }: { children: ReactNode; revision?: string }) {
	const [destinations, setDestinations] = useState<Destination[]>([]);
	return (
		<Register value={setDestinations}>
			<Locations value={{ destinations, revision }}>{children}</Locations>
		</Register>
	);
}

export function FindingTarget(target: Target) {
	const register = use(Register);
	if (!register) {
		return null;
	}
	return (
		<div
			className="empty:hidden"
			ref={(element) => {
				if (!element) {
					return;
				}
				const destination = { target, element };
				register((items) => [...items, destination]);
				return () => register((items) => items.filter((item) => item !== destination));
			}}
		/>
	);
}

function locate(
	piece: EvidencePiece,
	item: VisibleReference,
	revision: string | undefined,
	target: Target,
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
	const locations = use(Locations);
	if (!locations || !item || !piece) {
		return;
	}
	const matches = locations.destinations.flatMap(({ target, element }) => {
		const match = locate(piece, item, locations.revision, target);
		return match ? [{ element, ...match }] : [];
	});
	return matches.length === 1 ? matches[0] : undefined;
}
