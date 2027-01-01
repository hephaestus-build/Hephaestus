import { PlugIcon } from "lucide-react";

import type { Tool } from "@/api/types.gen";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Item, ItemContent, ItemGroup } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { toolSource } from "@/domain/integrations/tools";
import { SourceLabel } from "@/domain/items/SourceLabel";
import type { PanelState } from "@/lib/panel-state";

export interface ConnectedToolsProps {
	/** The tools of the workspace that the reader's access covers. */
	state: PanelState<{ tools: Pick<Tool, "key" | "name">[] }>;
}

/** The connected tools of the workspace that the reader has access to. */
export function ConnectedTools({ state }: ConnectedToolsProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your connected tools"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading connected tools…">
				<ItemGroup variant="outline" render={<ul />} className="max-w-3xl">
					{[0, 1].map((row) => (
						<Item key={row} render={<li />} variant="row">
							<ItemContent>
								<Skeleton className="h-4 w-28" />
							</ItemContent>
						</Item>
					))}
				</ItemGroup>
			</LoadingRegion>
		);
	}
	if (state.tools.length === 0) {
		return (
			<EmptyState
				icon={<PlugIcon />}
				title="No connected tools"
				description="When a workspace admin connects a tool that you have access to, it shows here."
			/>
		);
	}
	return (
		<div className="flex max-w-3xl flex-col gap-4">
			<p className="max-w-prose text-sm text-muted-foreground">
				The connected tools of this workspace that you have access to.
			</p>
			<ItemGroup variant="outline" render={<ul />} aria-label="Connected tools">
				{state.tools.map((tool) => (
					<Item key={tool.key} render={<li />} variant="row">
						<ItemContent>
							<SourceLabel source={{ ...toolSource(tool.key), name: tool.name }} />
						</ItemContent>
					</Item>
				))}
			</ItemGroup>
		</div>
	);
}
