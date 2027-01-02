import { createElement, lazy } from "react";
import type { FigJamBoardPage } from "@/api/types.gen";
import type { ItemParts, OwnItem } from "@/domain/integrations/contract/define-integration";
import { firstNonBlank } from "@/lib/text";
import { boardPart } from "./board-groups";

const BoardPart = lazy(async () => {
	const content = await import("@/integrations/figma/components/WorkContent");
	return { default: content.BoardPart };
});

const WorkPage = lazy(async () => {
	const page = await import("@/integrations/figma/components/WorkPage");
	return { default: page.WorkPage };
});

/** The reader's own submission of a FigJam board as the page of the item shows it. */
export function ownBoard({ work, board }: FigJamBoardPage): OwnItem {
	return {
		...work,
		// The page lists the submissions, and a board has no other history here.
		history: [],
		partLabel: (anchor) => {
			const part = boardPart(anchor, board);
			return part
				? (part.sticky?.text.slice(0, 48) ?? firstNonBlank(part.group.section?.name) ?? "Section")
				: null;
		},
		detail: () => ({
			renderItem: (parts: ItemParts) => createElement(WorkPage, { ...parts, board }),
			renderPart: (anchor: string, { review }: ItemParts) => {
				const part = boardPart(anchor, board);
				return part ? createElement(BoardPart, { ...part, review }) : undefined;
			},
		}),
	};
}
