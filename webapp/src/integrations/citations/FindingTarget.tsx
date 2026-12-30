import {
	createContext,
	use,
	useState,
	type ReactNode,
	type Dispatch,
	type SetStateAction,
} from "react";
import type { EvidencePiece, FigJamSection, VisibleReference } from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

type Target =
	| { messageTs: string; text: string }
	| { section: FigJamSection }
	| { passage: string };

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
): string | undefined {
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
			return "View message";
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
		target.passage.indexOf(piece.quote) === target.passage.lastIndexOf(piece.quote)
	) {
		return "View passage";
	}
	if (piece.kind !== "SECTION" || !("section" in target) || piece.version !== revision) {
		return;
	}
	const node = piece.nodes.find(
		({ element }) =>
			isAvailableReference(element) && belongs(element) && element.id === piece.selectedId,
	);
	return node &&
		target.section.elements.some(
			(entry) => `${revision}/${entry.id}` === piece.selectedId && entry.text === node.text,
		)
		? (target.section.title ?? "View section")
		: undefined;
}

export function useFindingDestination(piece: EvidencePiece | undefined, item?: VisibleReference) {
	const locations = use(Locations);
	if (!locations || !item || !piece) {
		return;
	}
	const matches = locations.destinations.flatMap(({ target, element }) => {
		const label = locate(piece, item, locations.revision, target);
		return hasText(label) ? [{ element, label }] : [];
	});
	return matches.length === 1 ? matches[0] : undefined;
}
