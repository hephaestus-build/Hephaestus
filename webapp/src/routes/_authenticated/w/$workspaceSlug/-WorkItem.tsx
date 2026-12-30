import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import { WorkHistory } from "@/areas/work/activity/WorkHistory";
import { WorkItemDetails, type WorkItemState } from "@/areas/work/items/WorkItemDetails";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { PageBack } from "@/components/patterns/details/PageBack";
import { reviewLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { refKey } from "@/integrations/items/ladder";
import { useArtwork } from "@/integrations/registry";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { entryLabel } from "@/lib/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const relationLabels = new Map([
	["PARENT", "Part of"],
	["CHILD", "Includes"],
	["CLOSES", "Closes"],
	["CLOSED_BY", "Closed by"],
]);

export function WorkItem({
	workspaceSlug,
	itemId,
	drawer,
}: {
	workspaceSlug: string;
	itemId: string;
	drawer?: { nested: boolean; path: LevelPath };
}) {
	const options = getWorkItemOptions({ path: { workspaceSlug, itemId } });
	// Each visit checks access to the discussion and the reader’s own review again.
	const query = useQuery({ ...options, staleTime: 0, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const artwork = useArtwork(query.data?.item.reference.origin.provider);
	const pageLink = (id: string) => (
		<Link to="/w/$workspaceSlug/work/items/$itemId" params={{ workspaceSlug, itemId: id }} />
	);
	const state = panelState(query, (detail): WorkItemState => {
		const { item, asOf, revision, relations, outcome, discussion, history, omitted, results } =
			detail;
		const native = isAvailableReference(item.reference)
			? artwork?.workDetail?.(detail, drawer ? 3 : 2)
			: undefined;
		const ref = native?.work?.reference;
		const matches =
			!native?.work ||
			(isAvailableReference(ref) &&
				ref.origin.provider === item.reference.origin.provider &&
				refKey(ref) === refKey(item.reference));
		return {
			...(matches ? native : undefined),
			history:
				history.length > 0 ? (
					<WorkHistory
						provider={item.reference.origin.provider}
						events={history}
						omitted={omitted}
					/>
				) : undefined,
			status: "ready",
			reference: item.reference,
			asOf,
			revision: revision ?? undefined,
			discussion,
			review: outcome
				? {
						recordedAt: outcome.recordedAt,
						counts: outcome.counts,
						results,
						link: (
							<Link
								to="/w/$workspaceSlug/practices"
								params={{ workspaceSlug }}
								search={{ view: "yours", ...detailSearch(reviewLevel(outcome.reviewId)) }}
							/>
						),
					}
				: undefined,
			links: relations.flatMap(({ kind, item: peer }) => {
				const { place } = item.reference;
				if (
					kind === "PARENT" &&
					peer.kind === "scm.repository" &&
					isVisibleReference(place) &&
					refKey(place) === refKey(peer.reference)
				) {
					return [];
				}
				const label = relationLabels.get(kind);
				return label !== undefined && isVisibleReference(peer.reference)
					? [{ label, reference: peer.reference, link: pageLink(peer.id) }]
					: [];
			}),
		};
	});
	return (
		<WorkItemDetails
			state={state}
			frame={
				drawer
					? { ...drawer, pageLink: pageLink(itemId) }
					: {
							back: (
								<PageBack
									parent={{
										path: `/w/${encodeURIComponent(workspaceSlug)}/work`,
										name: entryLabel("activity"),
									}}
								/>
							),
						}
			}
		/>
	);
}
