import { useState } from "react";

import { MetaRow } from "@/components/patterns/content/MetaRow";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { ResultCount } from "@/components/patterns/results/ResultCount";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import {
	Sheet,
	SheetBody,
	SheetContent,
	SheetHeader,
	SheetTitle,
	SheetTrigger,
} from "@/components/ui/sheet";
import { Skeleton } from "@/components/ui/skeleton";

type Entry = { id: string; title: string; author: string } & (
	| { kind: "Document"; text: string }
	| { kind: "Conversation"; messages: readonly string[] }
);
type Read =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; entries: readonly Entry[]; refreshing: boolean };

/**
 * The route supplies StandardPageSurface once. PageLayout keeps the same width through all states.
 * A sheet keeps the search and scroll position in place. Use a route for a shareable destination.
 */
export default function ReadingList({ state }: { state: Read }) {
	const [search, setSearch] = useState("");
	const query = search.trim().toLowerCase();
	const matches =
		state.status === "ready"
			? state.entries.filter((entry) =>
					[entry.title, entry.kind, entry.author].some((value) =>
						value.toLowerCase().includes(query),
					),
				)
			: [];
	return (
		<StandardPageSurface>
			<PageLayout width="reading">
				<PageHeader title="Documents and conversations" />
				<FilterToolbar
					hasFilter={search.length > 0}
					onReset={() => setSearch("")}
					actions={
						<ResultCount
							total={state.status === "ready" ? matches.length : undefined}
							noun={["entry", "entries"]}
							hasFilter={query.length > 0}
						/>
					}
				>
					<Field className="max-w-sm">
						<FieldLabel>Search by title, type or name</FieldLabel>
						<Input type="search" value={search} onValueChange={setSearch} />
					</Field>
				</FilterToolbar>
				{state.status === "loading" && (
					<LoadingRegion label="Loading documents and conversations…">
						<div className="grid gap-2">
							<Skeleton className="h-16 w-full" />
							<Skeleton className="h-16 w-full" />
						</div>
					</LoadingRegion>
				)}
				{state.status === "error" && (
					<QueryErrorAlert
						title="We could not load your reading list"
						error={state.error}
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<section aria-label="Results" aria-busy={state.refreshing}>
						{state.entries.length === 0 && <EmptyState title="No documents or conversations yet" />}
						{state.entries.length > 0 && matches.length === 0 && (
							<EmptyState
								title="No matches"
								description="Try another search or choose Clear to see all entries."
							/>
						)}
						{matches.length > 0 && (
							<ItemGroup variant="outline" render={<ul />}>
								{matches.map((entry) => (
									<Item variant="row" render={<li />} key={entry.id}>
										<ItemContent>
											<ItemTitle>{entry.title}</ItemTitle>
											<MetaRow
												captions={[entry.kind, entry.author]}
												className="text-xs text-muted-foreground"
											/>
										</ItemContent>
										<ItemActions>
											<Sheet>
												<SheetTrigger
													render={
														<Button
															variant="outline"
															size="sm"
															aria-label={`Open ${entry.title}`}
														/>
													}
												>
													Open
												</SheetTrigger>
												<SheetContent>
													<SheetHeader>
														<SheetTitle>{entry.title}</SheetTitle>
													</SheetHeader>
													<SheetBody aria-label="Entry">
														{entry.kind === "Document" ? (
															<p>{entry.text}</p>
														) : (
															<ol className="space-y-3">
																{entry.messages.map((message) => (
																	<li key={message}>{message}</li>
																))}
															</ol>
														)}
													</SheetBody>
												</SheetContent>
											</Sheet>
										</ItemActions>
									</Item>
								))}
							</ItemGroup>
						)}
					</section>
				)}
			</PageLayout>
		</StandardPageSurface>
	);
}
