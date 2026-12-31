import { createContext, type ComponentType, type ReactElement } from "react";
import type { PanelState } from "@/lib/panel-state";

export type ComparisonState =
	| PanelState<{ before: string; after: string }>
	/** The tool did not give both texts, or the reader can no longer open one of them. */
	| { status: "unavailable"; onRetry: () => void; pending: boolean };

export interface ComparisonProps {
	workspaceSlug: string;
	itemId: string;
	from: string;
	to: string;
	children: (comparison: ComparisonState) => ReactElement;
}

export const WorkComparison = createContext<ComponentType<ComparisonProps> | undefined>(undefined);
