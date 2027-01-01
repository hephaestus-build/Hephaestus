import type { ComponentType, ReactNode } from "react";
import type { EvidenceLine, EvidenceNode, EvidencePassage } from "@/api/types.gen";
import type { NativeProps } from "@/domain/integrations/contract/native";
import type { Visible } from "@/domain/items/item-reference";

export interface VisibleTurn {
	author: Visible;
	message: Visible;
	text: string;
	sent?: Date;
	edited?: boolean;
}

export type BoardNode = EvidenceNode & { element: Visible };

export interface CitationViews {
	Turn?: ComponentType<{ turn: VisibleTurn; byline: ReactNode }>;
	Resolution?: ComponentType<{ resolved: boolean }>;
	surface?: string;
	groupByDay?: boolean;
	Diff?: ComponentType<{
		diff: {
			location: string;
			url?: string;
			text: string;
			lines: readonly EvidenceLine[];
			selection?: { side: "OLD" | "NEW"; startLine: number; endLine: number };
		};
		path: string;
		review?: { turn: VisibleTurn; suggestion?: string };
		annotation?: ReactNode;
		children: ReactNode;
	}>;
	Passage?: ComponentType<
		Pick<EvidencePassage, "headings" | "text" | "quote"> & { annotation?: ReactNode }
	>;
	Selection?: ComponentType<{
		byId: ReadonlyMap<string, BoardNode>;
		section: BoardNode;
		selectedId: string;
		annotation?: ReactNode;
	}>;
	Comment?: ComponentType<NativeProps>;
}
