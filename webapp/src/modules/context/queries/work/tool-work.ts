import type { ReactElement, ReactNode } from "react";

import type { WorkSearch } from "@/modules/context/queries/activity/activity-search";

/** What the page of one tool puts into the frame of Work. */
export interface ToolWorkParts {
	/** The tool's own controls. They stand after Tool, Type and Status, and before Person. */
	filters?: ReactNode;
	/** The numbers and charts of the tool, over its list. */
	insights?: ReactNode;
	list: ReactNode;
}

/** The head and the bar that every tool and both views share, around the parts of one page. */
export type WorkFrameOf = (parts: ToolWorkParts & { notice?: ReactNode }) => ReactElement;

export interface ToolWorkProps {
	/** The key of the tool as the address has it, such as `outline`. */
	tool: string;
	workspaceSlug: string;
	search: WorkSearch;
	frame: WorkFrameOf;
}
