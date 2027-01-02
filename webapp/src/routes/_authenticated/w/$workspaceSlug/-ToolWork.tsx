import { type ComponentType, lazy, type ReactElement, Suspense } from "react";

import { LevelLoading } from "@/components/patterns/status/LevelStates";
import type { WorkPage } from "@/domain/integrations/contract/define-integration";
import { byProvider } from "@/domain/integrations/registry";
import type { ToolWorkProps } from "@/modules/context/queries/work/tool-work";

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
