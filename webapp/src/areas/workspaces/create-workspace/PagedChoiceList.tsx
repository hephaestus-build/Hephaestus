import { SearchIcon } from "lucide-react";
import { type ReactNode, type SubmitEvent, useState } from "react";

import { cn } from "cn";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InputGroup, InputGroupAddon, InputGroupInput } from "@/components/ui/input-group";
import { Skeleton } from "@/components/ui/skeleton";
import { hasText } from "@/lib/text";

/** One page of a GitLab list, as the server reads it with the token. */
export type PagedChoices<Item> =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			items: Item[];
			/** The page shown, from 1. */
			page: number;
			hasNextPage: boolean;
			/** The search this page answers; empty for the whole list. */
			search: string;
	  };

export interface PagedChoiceListProps<Item> {
	/** What the list holds, as its labels name it. */
	noun: "group" | "project";
	/** What is chosen so far, on this page or another. */
	selection: string;
	choices: PagedChoices<Item>;
	errorTitle: string;
	onSearch: (search: string) => void;
	onPreviousPage: () => void;
	onNextPage: () => void;
	/** The control for a page that has items. */
	children: (items: Item[]) => ReactNode;
}

/** A GitLab list to choose from, read and searched on GitLab one page at a time. */
export function PagedChoiceList<Item>({
	noun,
	selection,
	choices,
	errorTitle,
	onSearch,
	onPreviousPage,
	onNextPage,
	children,
}: PagedChoiceListProps<Item>) {
	// The search being typed; the list shows the last one sent. It starts from the search the shown
	// page answers, so coming back does not show a filtered list under an empty box.
	const [draft, setDraft] = useState(() => (choices.status === "ready" ? choices.search : ""));
	const isOnlyPage = choices.status === "ready" && choices.page === 1 && !choices.hasNextPage;
	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		onSearch(draft.trim());
	};

	return (
		<div className="flex flex-col gap-3">
			<form role="search" onSubmit={submit} className="flex gap-2">
				<InputGroup>
					<InputGroupAddon>
						<SearchIcon aria-hidden />
					</InputGroupAddon>
					<InputGroupInput
						type="search"
						aria-label={`Search ${noun}s`}
						placeholder={`Search ${noun}s`}
						value={draft}
						onChange={(event) => setDraft(event.target.value)}
					/>
				</InputGroup>
				<Button type="submit" variant="outline">
					Search
				</Button>
			</form>

			{/* Exists before its words change, so a screen reader hears each new choice. */}
			<p role="status" className="text-sm break-words text-muted-foreground">
				{selection}
			</p>

			{choices.status === "loading" && (
				<div className="flex flex-col gap-3" aria-busy="true">
					<span className="sr-only">Loading {noun}s…</span>
					{["w-40", "w-56", "w-32"].map((width) => (
						<div key={width} className="flex items-start gap-3" aria-hidden>
							<Skeleton className="size-4 shrink-0" />
							<div className="flex flex-col gap-1.5">
								<Skeleton className={cn("h-4", width)} />
								<Skeleton className="h-3 w-48" />
							</div>
						</div>
					))}
				</div>
			)}

			{choices.status === "error" && (
				<QueryErrorAlert
					error={choices.error}
					title={errorTitle}
					pending={choices.pending}
					onRetry={choices.onRetry}
				/>
			)}

			{/* A page can come back empty while another page still holds items. */}
			<AlertRegion>
				{choices.status === "ready" && choices.items.length === 0 && (
					<p className="text-sm text-muted-foreground">
						{hasText(choices.search) ? `No matching ${noun}s` : `No ${noun}s to show`}
						{isOnlyPage ? "." : " on this page."}
					</p>
				)}
			</AlertRegion>

			{choices.status === "ready" && choices.items.length > 0 && children(choices.items)}

			{choices.status === "ready" && (choices.page > 1 || choices.hasNextPage) && (
				<nav
					aria-label={noun === "group" ? "Group pages" : "Project pages"}
					className="flex items-center justify-between gap-2"
				>
					<Button variant="outline" size="sm" disabled={choices.page <= 1} onClick={onPreviousPage}>
						Previous page
					</Button>
					<span className="text-sm text-muted-foreground">Page {choices.page}</span>
					<Button variant="outline" size="sm" disabled={!choices.hasNextPage} onClick={onNextPage}>
						Next page
					</Button>
				</nav>
			)}
		</div>
	);
}
