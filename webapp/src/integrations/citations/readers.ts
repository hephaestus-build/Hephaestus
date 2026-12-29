import { createContext, type ComponentType, type ReactElement } from "react";

import type { EvidencePiece, GetBoardEvidenceData, GetOwnEvidenceData } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";

/** Indices address the original lists in the result, before grouping or filtering. */
export type EvidenceLocator =
	| { piece: "CITATION" | "QUESTION"; index: number; discussion?: boolean }
	| { piece: "PROBLEM"; problemId: string; index: number; discussion?: boolean }
	| { piece: "EXAMPLE"; discussion?: boolean }
	| { piece: "HEADER" }
	| { piece: "COMMENT" };

export interface ResultEvidenceProps {
	resultId: GetOwnEvidenceData["path"]["resultId"];
	locator: EvidenceLocator;
}

export type BoardResultEvidenceProps = Omit<GetBoardEvidenceData["path"], "workspaceSlug">;
export type EvidenceState = PanelState<{ piece: EvidencePiece }>;

interface Audience {
	workspaceSlug: string;
	/** Stable authenticated principal, independent of the person named in a result. */
	reader: string;
}

interface Editor extends Audience {
	/** Read the raw host token at request time. */
	auth: () => string | Promise<string>;
}

interface Read<Request> {
	request: Request;
	children: (state: EvidenceState) => ReactElement;
}

export type OwnReaderProps = Audience & Read<ResultEvidenceProps>;
export type BoardReaderProps = Editor & Read<BoardResultEvidenceProps>;

/** Leave unset outside the authenticated workspace. */
export const EvidenceReaderContext = createContext<
	(Audience & { Reader: ComponentType<OwnReaderProps> }) | null
>(null);

/** The board editor supplies a separate reader with its host session. */
export const BoardEvidenceReaderContext = createContext<
	(Editor & { Reader: ComponentType<BoardReaderProps> }) | null
>(null);
