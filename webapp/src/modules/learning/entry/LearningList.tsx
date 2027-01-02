import { SearchXIcon } from "lucide-react";
import type { ReactNode } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { SearchInput } from "@/components/ui/input-group";
import { ItemGroup } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";

export interface LearningListProps {
	/** One sentence on what the reader finds here. */
	description: string;
	/** What the list holds, in the plural and in lower case: "activities". */
	what: string;
	state: LoadState;
	/** Nothing is in the workspace, so there is nothing to search. */
	empty: boolean;
	/** The search and the filter left nothing. */
	noMatch: boolean;
	/** The page keeps it in the address. */
	search: string;
	onSearchChange: (search: string) => void;
	/** Removes the search and every filter. */
	onClear: () => void;
	filter?: ReactNode;
	children: ReactNode;
}

const SEARCH_ID = "learning-search";
const LOADING_ROWS = ["first", "second", "third", "fourth", "fifth"];

/** One list of Learning: what it is for, a search, and the entries. */
export function LearningList({
	description,
	what,
	state,
	empty,
	noMatch,
	search,
	onSearchChange,
	onClear,
	filter,
	children,
}: LearningListProps) {
	// The button that clears leaves with the empty result.
	const clearRef = useFocusOnLeave(SEARCH_ID);
	let body = children;
	if (state.status === "loading") {
		body = (
			<LoadingRegion label={`Loading ${what}`}>
				<ItemGroup variant="outline">
					{LOADING_ROWS.map((row) => (
						<div key={row} className="space-y-1.5 px-4 py-3">
							<Skeleton className="h-5 w-64 max-w-full" />
							<Skeleton className="h-4 w-full max-w-lg" />
						</div>
					))}
				</ItemGroup>
			</LoadingRegion>
		);
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				title={`We could not load the ${what}`}
				retrySubject={what}
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (empty) {
		body = <EmptyState title={`No ${what} here yet`} description="A workspace admin adds them." />;
	} else if (noMatch) {
		body = (
			<EmptyState
				icon={<SearchXIcon />}
				title="Nothing found"
				description="Try fewer or other words."
				action={
					<Button ref={clearRef} variant="outline" onClick={onClear}>
						Show all {what}
					</Button>
				}
			/>
		);
	}
	return (
		<PageLayout>
			<PageHeader title="Learning" description={description} />
			<div className="flex flex-col gap-6">
				{state.status === "ready" && !empty && (
					<div className="flex flex-wrap items-center gap-3">
						<SearchInput
							id={SEARCH_ID}
							aria-label={`Search ${what}`}
							placeholder={`Search ${what}`}
							className="w-full sm:w-72"
							value={search}
							onValueChange={onSearchChange}
						/>
						{filter}
					</div>
				)}
				{body}
			</div>
		</PageLayout>
	);
}
