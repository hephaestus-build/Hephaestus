import { Link } from "@tanstack/react-router";
import { PlusIcon } from "lucide-react";
import { useState } from "react";

import type { ConversationSummary, MessageMatch } from "@/api/types.gen";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { conversationSource } from "@/domain/integrations/conversation";
import { formatDateTime } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { OPENS_CONVERSATION } from "@/modules/platform/navigation/shared/open-confirmation";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

/** The server's limit for the words of a search. */
const SEARCH_MAX_LENGTH = 512;

const chatTool = conversationSource("TOOL")?.source.name;

/** A match as the page shows it: `at` is a date once the client has read the answer. */
export type MatchedMessage = Omit<MessageMatch, "at"> & { at: Date };

export interface MessageSearch {
	/** The words that `state` answers. */
	term: string;
	state: PanelState<{ matches: MatchedMessage[] } & MorePages>;
}

export interface ConversationListProps {
	workspaceSlug: string;
	/** The conversations in the order of the server, without threads. */
	state: PanelState<{ conversations: ConversationSummary[] }>;
	/** Absent until the reader searches. */
	search?: MessageSearch;
	/** An empty term ends the search. */
	onSearch: (term: string) => void;
	/** A new conversation or a change of one is in flight. */
	changing: boolean;
	changeError?: unknown;
	onNew: () => void;
	/** Archives an open conversation and reopens an archived one. */
	onArchiveChange: (conversation: ConversationSummary) => void;
}

/** The reader's conversations with Hephaestus, and a search through their messages. */
export function ConversationList({
	workspaceSlug,
	state,
	search,
	onSearch,
	changing,
	changeError,
	onNew,
	onArchiveChange,
}: ConversationListProps) {
	const [words, setWords] = useState(search?.term ?? "");
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your conversations"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading conversations…">
				<ItemGroup variant="outline" render={<ul />} className="max-w-3xl">
					{[0, 1].map((row) => (
						<Item key={row} render={<li />} variant="row">
							<ItemContent>
								<Skeleton className="h-4 w-40" />
							</ItemContent>
						</Item>
					))}
				</ItemGroup>
			</LoadingRegion>
		);
	}
	const newConversation = (
		<Button size="sm" pending={changing} onClick={onNew}>
			<PlusIcon data-icon="inline-start" />
			New conversation
		</Button>
	);
	return (
		<div className="flex max-w-3xl flex-col gap-4">
			<div className="flex flex-wrap items-center justify-between gap-3">
				<form
					role="search"
					className="flex min-w-0 flex-1 items-center gap-2"
					onSubmit={(event) => {
						event.preventDefault();
						onSearch(words.trim());
					}}
				>
					<SearchInput
						aria-label="Search your messages"
						placeholder="Search your messages"
						className="max-w-xs"
						maxLength={SEARCH_MAX_LENGTH}
						value={words}
						onChange={(event) => setWords(event.target.value)}
					/>
					<Button
						type="submit"
						variant="outline"
						size="sm"
						pending={search?.state.status === "loading"}
					>
						Search
					</Button>
				</form>
				{state.conversations.length > 0 && newConversation}
			</div>
			{search !== undefined && (
				<SearchResults
					workspaceSlug={workspaceSlug}
					search={search}
					onClear={() => {
						setWords("");
						onSearch("");
					}}
				/>
			)}
			{changeError !== undefined && (
				<QueryErrorAlert error={changeError} title="We could not change your conversations" />
			)}
			{state.conversations.length === 0 ? (
				<EmptyState
					title="No conversation yet"
					description="Start one to ask Hephaestus about your work."
					action={newConversation}
				/>
			) : (
				<ItemGroup variant="outline" render={<ul />} aria-label="Conversations">
					{state.conversations.map((conversation, index) => {
						const name =
							conversation.id === "main" ? "Main conversation" : `Conversation ${index + 1}`;
						return (
							<Item key={conversation.id} render={<li />} variant="row">
								<ItemContent>
									<ItemTitle>
										<InlineLink
											render={
												<Link
													to="/w/$workspaceSlug/conversation"
													params={{ workspaceSlug }}
													search={{ conversation: conversation.id }}
													data-agent-confirm={OPENS_CONVERSATION}
												/>
											}
										>
											{name}
										</InlineLink>
										{conversation.archived && <Badge variant="muted">Archived</Badge>}
									</ItemTitle>
								</ItemContent>
								{conversation.id !== "main" && (
									<ItemActions>
										<Button
											variant="outline"
											size="sm"
											disabled={changing}
											aria-label={`${conversation.archived ? "Reopen" : "Archive"} ${name}`}
											onClick={() => onArchiveChange(conversation)}
										>
											{conversation.archived ? "Reopen" : "Archive"}
										</Button>
									</ItemActions>
								)}
							</Item>
						);
					})}
				</ItemGroup>
			)}
		</div>
	);
}

interface SearchResultsProps {
	workspaceSlug: string;
	search: MessageSearch;
	onClear: () => void;
}

function SearchResults({ workspaceSlug, search: { term, state }, onClear }: SearchResultsProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Searching your messages…">
				<Skeleton className="h-4 w-56" />
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not search your messages"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { matches } = state;
	const count = `${formatNumber(matches.length)} ${matches.length === 1 ? "message" : "messages"}`;
	return (
		<section aria-label="Search results" className="flex flex-col gap-2">
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
				<p role="status" className="text-sm">
					{matches.length === 0
						? `No message has “${term}”.`
						: `${count}${state.hasMore ? " so far" : ""} with “${term}”. Open one to read it.`}
				</p>
				<Button variant="ghost" size="sm" onClick={onClear}>
					Close results
				</Button>
			</div>
			{matches.length > 0 && (
				<ul className="flex flex-col gap-1 text-sm">
					{matches.map((match) => (
						<li key={`${match.conversation}/${match.entryId}`}>
							{match.roomId === undefined ? (
								<span className="text-muted-foreground">
									{chatTool} · {formatDateTime(match.at)}
								</span>
							) : (
								<InlineLink
									render={
										<Link
											to="/w/$workspaceSlug/conversation"
											params={{ workspaceSlug }}
											search={{
												conversation: match.roomId,
												entry: match.entryId,
												thread: match.parentEntryId,
											}}
											data-agent-confirm={OPENS_CONVERSATION}
										/>
									}
								>
									Message of {formatDateTime(match.at)}
								</InlineLink>
							)}
						</li>
					))}
				</ul>
			)}
			<LoadMore
				hasMore={state.hasMore}
				isLoadingMore={state.isLoadingMore}
				loadMoreError={state.loadMoreError}
				onLoadMore={state.onLoadMore}
				items="more messages"
				loadOnPress
			/>
		</section>
	);
}
