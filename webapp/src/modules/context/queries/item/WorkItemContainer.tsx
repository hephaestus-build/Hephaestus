import { useInfiniteQuery, useQueries } from "@tanstack/react-query";
import { useLocation } from "@tanstack/react-router";
import type { ReactElement } from "react";

import { getWorkHistoryInfiniteOptions, getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import type { VisibleReference } from "@/api/types.gen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { useArtwork } from "@/domain/integrations/artwork";
import type { Artwork } from "@/domain/integrations/contract/define-integration";
import { typeOfReference } from "@/domain/integrations/registry";
import type { Arrival } from "@/domain/items/ArrivalTarget";
import { refKey } from "@/domain/items/item-reference";
import { refText } from "@/domain/items/ladder";
import { WorkLink } from "@/domain/items/WorkLink";
import { entryLabel } from "@/domain/navigation/navigation-labels";
import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import { panelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { WorkHistory } from "@/modules/context/queries/activity/WorkHistory";
import { partLabel } from "@/modules/context/queries/work/item-part";
import { loadedPages, nextCursorOf, pageContents } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { isOwnItem, type OpenedItem, type OwnItemReads, useOpenedItem } from "./use-opened-item";
import { WorkItemDetails, type WorkItemState } from "./WorkItemDetails";

const relationLabels = new Map([
	["PARENT", "Part of"],
	["CHILD", "Includes"],
	["CLOSES", "Closes"],
	["CLOSED_BY", "Closed by"],
]);

/** A tool with its own read brings its content. Another tool draws it from the shared answer. */
function contentOf(opened: OpenedItem, artwork: Artwork | undefined, level: 2 | 3) {
	return isOwnItem(opened) ? opened.detail(level) : artwork?.workDetail?.(opened, level);
}

function useEarlierHistory(workspaceSlug: string, itemId: string, count: number) {
	const cursor = String(count);
	const options = {
		...getWorkHistoryInfiniteOptions({ path: { workspaceSlug, itemId }, query: { cursor } }),
		initialPageParam: cursor,
		getNextPageParam: nextCursorOf,
	};
	const pages = useInfiniteQuery({ ...options, enabled: false, retry: false, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, pages.isError, pages.error);
	return {
		events: pageContents(loadedPages(pages.data)),
		earlier: {
			hasMore: pages.data === undefined || pages.hasNextPage,
			isLoadingMore: pages.isFetching,
			loadMoreError: pages.isError ? pages.error : undefined,
			onLoadMore: () => {
				void pages.fetchNextPage({ cancelRefetch: false });
			},
		},
	};
}

function historyOf(
	itemId: string,
	opened: OpenedItem,
	native: ReturnType<typeof contentOf>,
	previous: ReturnType<typeof useEarlierHistory>,
) {
	const { item, history, earlier } = opened;
	if (
		item.id !== itemId ||
		!isAvailableReference(item.reference) ||
		(history.length === 0 && !native?.historyDetails)
	) {
		return;
	}
	return (
		<WorkHistory
			provider={item.reference.origin.provider}
			events={earlier === true ? [...history, ...previous.events] : history}
			discussions={native?.discussions}
			historyDetails={native?.historyDetails}
			earlier={earlier === true ? previous.earlier : undefined}
		/>
	);
}

/** What a question about the open work carries. Without a name the work is not open for the reader. */
export interface OpenWork {
	name?: string;
	part?: string;
	revision?: string | null;
}

export interface WorkItemContainerProps {
	reads: OwnItemReads;
	workspaceSlug: string;
	itemId: string;
	/** The type of the item as the tools name it, where the address has it. It names the tool that reads the item. */
	type?: string;
	panel?: boolean;
	part?: string;
	at?: Arrival;
	partLink?: (anchor: string) => ReactElement;
	/** What Hephaestus says about the item, or about the one part of it that is open. */
	review: (opened: OpenedItem, place: { level: 2 | 3; partOnly: boolean }) => ReactElement;
	/** Wraps the page, so that a question can name what is open. */
	question: (open: OpenWork, page: ReactElement) => ReactElement;
}

/** Reads one item, its history and the work that it links to. */
export function WorkItemContainer({
	reads,
	workspaceSlug,
	itemId,
	type,
	panel = false,
	part,
	at,
	partLink,
	review,
	question,
}: WorkItemContainerProps) {
	const hash = useLocation({
		select: (location) => (location.maskedLocation ?? location).hash,
	});
	const target = workTarget(hash);
	const selected = part ?? target.part;
	const query = useOpenedItem(reads, workspaceSlug, itemId, type);
	const previous = useEarlierHistory(workspaceSlug, itemId, query.data?.history.length ?? 0);
	const artwork = useArtwork(query.data?.item.reference.origin.provider);
	const open = openWorkIn(
		query.isSuccess && query.isFetchedAfterMount ? query.data : undefined,
		selected,
	);
	// A closing reference identifies the issue but may omit its state. Closing a
	// request does not imply the issue was closed.
	const peers =
		query.isSuccess && query.isFetchedAfterMount
			? query.data.relations.filter(
					({ kind, item }) =>
						kind === "CLOSES" &&
						isAvailableReference(item.reference) &&
						!item.reference.state &&
						item.reference.origin.provider === query.data.item.reference.origin.provider &&
						item.reference.origin.sourceKey === query.data.item.reference.origin.sourceKey,
				)
			: [];
	const linked = useQueries({
		queries: peers.map(({ item }) => ({
			...getWorkItemOptions({ path: { workspaceSlug, itemId: item.id } }),
			retry: false,
			staleTime: 0,
			gcTime: 0,
		})),
	});
	function linkedReference(peer: { id: string; reference: VisibleReference }) {
		const match = linked[peers.findIndex(({ item }) => item.id === peer.id)];
		if (
			match?.isSuccess !== true ||
			match.isFetching ||
			match.data.item.id !== peer.id ||
			!isAvailableReference(match.data.item.reference) ||
			refKey(match.data.item.reference) !== refKey(peer.reference)
		) {
			return peer.reference;
		}
		const work = artwork?.workDetail?.(match.data, 2)?.work;
		if (
			!work ||
			!isAvailableReference(work.reference) ||
			refKey(work.reference) !== refKey(peer.reference)
		) {
			return peer.reference;
		}
		const signal = artwork.state?.(peer.reference.kind, work.state);
		return signal
			? { ...peer.reference, state: { code: work.state, name: signal.label } }
			: peer.reference;
	}
	const pageLink = (id: string, itemType?: string) => (
		<WorkLink workspaceSlug={workspaceSlug} itemId={id} itemType={itemType} />
	);
	const state = panelState(query, (opened): WorkItemState => {
		// A timeline actor or linked issue can keep an earlier detail in the cache.
		if (!query.isFetchedAfterMount) {
			return { status: "loading" };
		}
		const { item, asOf, revision, relations } = opened;
		const level = panel ? 3 : 2;
		const native = isAvailableReference(item.reference)
			? contentOf(opened, artwork, level)
			: undefined;
		const ref = native?.work?.reference;
		const matches =
			!native?.work ||
			(isAvailableReference(ref) &&
				ref.origin.provider === item.reference.origin.provider &&
				refKey(ref) === refKey(item.reference));
		return {
			...(matches ? native : undefined),
			history: matches ? historyOf(itemId, opened, native, previous) : undefined,
			status: "ready",
			reference: item.reference,
			asOf,
			revision: matches && native?.shownCommit === revision ? undefined : (revision ?? undefined),
			review: review(opened, { level, partOnly: selected !== undefined }),
			links: relations.flatMap(({ kind, item: peer }) => {
				const { place } = item.reference;
				if (
					kind === "PARENT" &&
					(peer.kind === "github.repository" || peer.kind === "gitlab.project") &&
					isVisibleReference(place) &&
					refKey(place) === refKey(peer.reference)
				) {
					return [];
				}
				const label = relationLabels.get(kind);
				return label !== undefined && isVisibleReference(peer.reference)
					? [
							{
								label,
								reference: linkedReference(peer),
								link: pageLink(peer.id, typeOfReference(peer.reference)),
							},
						]
					: [];
			}),
		};
	});
	return question(
		open,
		<WorkItemDetails
			state={state}
			at={at ?? target.at}
			part={selected}
			itemLink={pageLink}
			partLink={
				partLink ??
				((anchor) => (
					<WorkLink
						workspaceSlug={workspaceSlug}
						itemId={itemId}
						itemType={type}
						hash={encodeURI(anchor).replaceAll("#", "%23")}
					/>
				))
			}
			frame={
				panel
					? "panel"
					: {
							back: (
								<PageBack
									parent={
										selected === undefined
											? {
													path: `/w/${encodeURIComponent(workspaceSlug)}/work`,
													name: entryLabel("activity"),
												}
											: {
													path: `/w/${encodeURIComponent(workspaceSlug)}/work/items/${encodeURIComponent(itemId)}`,
													search: type === undefined ? undefined : { type },
													name: state.status === "ready" ? state.reference.noun.one : "item",
												}
									}
								/>
							),
						}
			}
		/>,
	);
}

/** How a question names the open work. A part that the tool does not find here is not named. */
function openWorkIn(detail: OpenedItem | undefined, selected: string | undefined): OpenWork {
	const reference = detail?.item.reference;
	if (!detail || !isAvailableReference(reference)) {
		return {};
	}
	const part = hasText(selected) ? partLabel(selected, detail) : null;
	return {
		name: [refText(reference, "named"), part].filter(hasText).join(" · "),
		part: hasText(part) ? selected : undefined,
		revision: detail.revision,
	};
}

/** The router decodes words in a fragment, but preserves escaped separators and percent signs. */
function workTarget(hash: string): { part?: string; at?: Arrival } {
	if (!/^(?:file|frame|section|sticky|message|passage|at):/u.test(hash)) {
		return {};
	}
	let anchor;
	try {
		anchor = decodeURIComponent(hash);
	} catch {
		return { part: "" };
	}
	if (!anchor.startsWith("at:")) {
		return { part: anchor };
	}
	const separator = anchor.indexOf(":", 3);
	const part = anchor.slice(3, separator);
	const id = anchor.slice(separator + 1);
	if (
		separator > 3 &&
		id.trim() &&
		(part === "COMMENT" || part === "DESCRIPTION" || part === "PASSAGE" || part === "MESSAGE")
	) {
		return { at: { part, id } };
	}
	return {};
}
