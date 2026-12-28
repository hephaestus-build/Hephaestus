import type { ItemRef } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { itemName } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";

type Work = Pick<ItemRef, "id" | "container" | "label" | "title" | "provider" | "kind">;

export function workLabel(item: Work) {
	return [item.container, itemName(item), item.title].filter(Boolean).join(" · ");
}

export function PracticeTestWork({
	state,
	selected,
	onSelect,
	allowUrl,
}: {
	state: PanelState<{ items: Work[]; onMore?: () => void; pending: boolean }>;
	selected?: string;
	onSelect: (id: string | undefined) => void;
	allowUrl: boolean;
}) {
	if (state.status === "loading") {
		return <Skeleton className="h-10 w-full" role="status" aria-label="Loading work" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load work" {...state} />;
	}
	const options = state.items.map((item) => ({ label: workLabel(item), value: item.id }));
	return (
		<div className="flex flex-wrap items-end gap-2">
			{options.length === 0 ? (
				<p className="text-sm">No matching work on this page.</p>
			) : (
				<Field className="min-w-0 flex-1">
					<FieldLabel>Work in this workspace</FieldLabel>
					<Select
						items={[
							{ value: "", label: allowUrl ? "Enter a URL below" : "Choose work" },
							...options,
						]}
						value={selected ?? ""}
						onValueChange={(value) => onSelect(value === "" || value == null ? undefined : value)}
					>
						<SelectTrigger className="w-full">
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="Work in this workspace" />
					</Select>
				</Field>
			)}
			{state.onMore && (
				<Button variant="outline" pending={state.pending} onClick={state.onMore}>
					Load more work
				</Button>
			)}
		</div>
	);
}
