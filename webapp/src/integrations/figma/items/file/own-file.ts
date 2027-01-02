import type { ReactElement } from "react";
import type { FigmaFilePage } from "@/api/types.gen";
import type { ItemParts, OwnItem } from "@/domain/integrations/contract/define-integration";
import { linkedFrame } from "@/integrations/figma/selection";

import { nodeTitle } from "./node-title";

/** The frame that an address names, with its version where the address has one. */
export interface LinkedFrame {
	node: string;
	version?: string;
}

/** A Figma file as the page of the item shows it. `page` draws the file, or the one frame of it that is open. */
export function ownFile(
	{ work, parts: nodes }: FigmaFilePage,
	page: (parts: ItemParts, anchor?: string, frame?: LinkedFrame) => ReactElement,
): OwnItem {
	return {
		...work,
		history: [],
		partLabel: (anchor) => {
			const frame = linkedFrame(anchor);
			return frame ? nodeTitle(nodes, frame.node) : null;
		},
		detail: () => ({
			renderItem: (parts) => page(parts),
			renderPart: (anchor, parts) => {
				const frame = linkedFrame(anchor);
				return frame ? page(parts, anchor, frame) : undefined;
			},
		}),
	};
}
