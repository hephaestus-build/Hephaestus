import { type ComponentType, lazy, type ReactElement, type ReactNode, Suspense } from "react";

import type { WorkSearch } from "@/areas/context/items/activity/activity-search";
import { LevelLoading } from "@/components/patterns/status/LevelStates";
import type { WorkPage } from "@/domain/integrations/contract/define-integration";
import { byProvider } from "@/domain/integrations/registry";

/** What the page of one tool puts into the frame of Work. */
export interface ToolWorkParts {
	/** The tool's own controls. They stand after Tool, Type and Status, and before Person. */
	filters?: ReactNode;
	/** The numbers and charts of the tool, over its list. */
	insights?: ReactNode;
	list: ReactNode;
}

export interface ToolWorkProps {
	/** The key of the tool as the address has it, such as `outline`. */
	tool: string;
	workspaceSlug: string;
	search: WorkSearch;
	frame: (parts: ToolWorkParts) => ReactElement;
}

const PAGES = {
	documents: lazy(async () => import("./-DocumentsWork")),
	threads: lazy(async () => import("./-ThreadsWork")),
	boards: lazy(async () => import("./-BoardsWork")),
} satisfies Record<WorkPage, ComponentType<ToolWorkProps>>;

function pageOf(tool: string) {
	const page = byProvider.get(tool.toUpperCase())?.workPage;
	return page && PAGES[page];
}

/** The one chosen tool, where it has a page of its own. Without one, the frame shows the shared list. */
export function toolPageOf(tools: readonly string[] = []): string | undefined {
	const [tool, ...more] = tools;
	return tool !== undefined && more.length === 0 && pageOf(tool) !== undefined ? tool : undefined;
}

/** The page of one tool under Work, inside the frame that all tools share. */
export function ToolWork(props: ToolWorkProps): ReactElement {
	const Page = pageOf(props.tool);
	const loading = props.frame({ list: <LevelLoading label="Loading work…" /> });
	return Page === undefined ? (
		loading
	) : (
		<Suspense fallback={loading}>
			<Page {...props} />
		</Suspense>
	);
}
