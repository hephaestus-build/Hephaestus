import { useQuery, useQueries } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { getOwnResultOptions, getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import type { WorkResult, VisibleReference } from "@/api/types.gen";
import { WorkHistory } from "@/areas/work/activity/WorkHistory";
import { WorkItemDetails, type WorkItemState } from "@/areas/work/items/WorkItemDetails";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { PageBack } from "@/components/patterns/details/PageBack";
import { claimCurrentnessNote } from "@/components/practice-vocabulary/claim-currentness";
import { reviewLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { refKey } from "@/integrations/items/ladder";
import { useArtwork } from "@/integrations/registry";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { entryLabel } from "@/lib/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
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
	const pageLink = (id: string) => (
		<Link to="/w/$workspaceSlug/work/items/$itemId" params={{ workspaceSlug, itemId: id }} />
	);
	const state = panelState(query, (detail): WorkItemState => {
		// A timeline actor or linked issue can keep an earlier detail in the cache.
		if (!query.isFetchedAfterMount) {
			return { status: "loading" };
		}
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
						results: results
							?.filter((result) => outcome.resultIds.includes(result.resultId))
							.map((result) => ({
								...result,
								evidence: (
									<ObservationEvidence
										workspaceSlug={workspaceSlug}
										result={result}
										reviewId={outcome.reviewId}
										itemId={item.id}
										reference={item.reference}
									/>
								),
							})),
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
					? [{ label, reference: linkedReference(peer), link: pageLink(peer.id) }]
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

function ObservationEvidence({
	workspaceSlug,
	reviewId,
	itemId,
	reference,
	result,
}: {
	workspaceSlug: string;
	reviewId: string;
	itemId: string;
	reference: VisibleReference;
	result: WorkResult;
}) {
	const options = getOwnResultOptions({ path: { workspaceSlug, resultId: result.resultId } });
	const query = useQuery({ ...options, retry: false, staleTime: 0, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const record = query.data;
	if (
		!query.isSuccess ||
		query.isFetching ||
		!record ||
		record.id !== result.resultId ||
		record.reviewId !== reviewId ||
		record.outcome !== result.outcome ||
		record.item.id !== itemId ||
		!isAvailableReference(record.item.reference) ||
		refKey(record.item.reference) !== refKey(reference)
	) {
		return null;
	}
	let note = claimCurrentnessNote(record);
	if (record.currentness === "STALE") {
		note =
			record.endReason === "WORK_CHANGED"
				? `The ${reference.noun.one} changed after this review.`
				: "This observation is out of date.";
	}
	const problems = record.problems.filter((problem) => problem.resultId === result.resultId);
	const citations = [
		...(record.evidence?.citations ?? []),
		...problems.flatMap((problem) => problem.citations),
	];
	const citation = citations.find(
		(entry) => entry.verification?.status === "VERIFIED" && hasText(entry.quote),
	);
	const suggestion = problems.find((problem) => hasText(problem.nextStep))?.nextStep;
	return (
		<div className="grid min-w-0 gap-2 wrap-anywhere">
			{hasText(note) && <p className="text-xs text-muted-foreground">{note}</p>}
			{citation && (
				<figure className="my-1 border-s-2 ps-3">
					{hasText(citation.path) && (
						<figcaption className="mb-1 font-mono text-xs text-muted-foreground">
							{citation.path}
							{citation.startLine !== null && <>:{citation.startLine}</>}
						</figcaption>
					)}
					<blockquote className="whitespace-pre-wrap">{citation.quote}</blockquote>
				</figure>
			)}
			{hasText(suggestion) && <p>{suggestion}</p>}
		</div>
	);
}
