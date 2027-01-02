import type { ComponentType, ReactElement, ReactNode } from "react";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import type { LoadState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { type RecordTableColumn, RecordTableSkeleton } from "./RecordTable";

/**
 * Where a record list stands, its rows aside: a filtered empty state has to carry the way out of
 * itself. Each list adds its rows to the `ready` state under its own name.
 */
export type RecordListStatus =
	| LoadState
	| { status: "empty"; filtered: false }
	| { status: "empty"; filtered: true; onClearFilters: () => void };

/** What a list says when it has nothing to show, filtered or not. */
export interface RecordListWords {
	errorTitle: string;
	icon: ComponentType;
	emptyTitle: string;
	filteredTitle: string;
	/** Where the records come from, said while there are none yet. */
	emptyDescription: string;
	/** What the list leaves out whatever the filters are, said after the way out of them. */
	filteredNote?: string;
}

export interface RecordListStateProps {
	state: RecordListStatus;
	"aria-label": string;
	columns: readonly RecordTableColumn[];
	/** Placeholder rows of the first load: the size of the page that is about to arrive. */
	loadingRows: number;
	words: RecordListWords;
	/** The table, handed what to say in it when it has no rows. */
	children: (empty: ReactNode) => ReactElement;
}

export function RecordListState({
	state,
	"aria-label": label,
	columns,
	loadingRows,
	words,
	children,
}: RecordListStateProps): ReactElement {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title={words.errorTitle}
				onRetry={state.onRetry}
				pending={state.pending}
			/>
		);
	}
	if (state.status === "loading") {
		return <RecordTableSkeleton aria-label={label} columns={columns} rows={loadingRows} />;
	}
	const Icon = words.icon;
	return children(
		state.status === "empty" && (
			<EmptyState
				variant="plain"
				icon={<Icon />}
				title={state.filtered ? words.filteredTitle : words.emptyTitle}
				description={
					state.filtered
						? ["Change or clear the filters to see more.", words.filteredNote]
								.filter(hasText)
								.join(" ")
						: words.emptyDescription
				}
				action={
					state.filtered && (
						<Button variant="outline" size="sm" onClick={state.onClearFilters}>
							Clear all filters
						</Button>
					)
				}
			/>
		),
	);
}
