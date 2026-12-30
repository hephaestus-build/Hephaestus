import { createContext, type ComponentType, type ReactElement } from "react";
import type { PanelState } from "@/lib/panel-state";

export type ComparisonState =
	| PanelState<{ before: string; after: string }>
	| { status: "unavailable" };

export interface ComparisonProps {
	workspaceSlug: string;
	itemId: string;
	from: string;
	to: string;
	children: (comparison: ComparisonState) => ReactElement;
}

export const WorkComparison = createContext<ComponentType<ComparisonProps> | undefined>(undefined);
