import { createContext, type ComponentType, type ReactElement } from "react";

import type { EvidencePiece, GetOwnEvidenceData } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";

/** Indices address the original lists in the check, before grouping or filtering. */
export type EvidenceLocator =
	| { piece: "CITATION" | "QUESTION"; index: number; discussion?: boolean }
	| { piece: "PROBLEM"; problemId: string; index: number; discussion?: boolean }
	| { piece: "EXAMPLE"; discussion?: boolean }
	| { piece: "HEADER" }
	| { piece: "COMMENT" };

export interface CheckEvidenceProps {
	checkId: GetOwnEvidenceData["path"]["checkId"];
	locator: EvidenceLocator;
}

export type EvidenceState = PanelState<{ piece: EvidencePiece }>;

interface Audience {
	workspaceSlug: string;
	/** Stable authenticated principal, independent of the person named in a check. */
	reader: string;
}

export interface OwnReaderProps extends Audience {
	request: CheckEvidenceProps;
	children: (state: EvidenceState) => ReactElement;
}

/** Leave unset outside the authenticated workspace. */
export const EvidenceReaderContext = createContext<
	(Audience & { Reader: ComponentType<OwnReaderProps> }) | null
>(null);
