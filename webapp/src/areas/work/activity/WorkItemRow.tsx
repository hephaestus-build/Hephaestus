import { PlayIcon } from "lucide-react";
import type { WorkItem } from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { ItemReference, RefGroup, useRefScope } from "@/integrations/items/ItemReference";
import { describeRef } from "@/integrations/items/ladder";
import { WorkCheck } from "@/integrations/items/WorkCheck";
import { isAvailableReference } from "@/lib/item-reference";
import { PeopleStack } from "./PeopleStack";

export interface WorkItemRowProps {
	work: WorkItem;
	/** Whose list the row is in; the author is named only when it is someone else. */
	viewerId: number;
	/**
	 * "Request review" at the row's end, on work the reader may ask a review of; `asking` while the
	 * ask is on its way. Absent where no review can be asked for from here.
	 */
	reviewNow?: { onReviewNow: () => void; asking: boolean };
}

/** Reviewer verdicts, team requests and checks are independent of the work’s lifecycle. */
export function WorkItemRow({ work, viewerId, reviewNow }: WorkItemRowProps) {
	const { reference, author } = work;
	const scope = useRefScope();
	const target = isAvailableReference(reference)
		? describeRef(reference, "placed", scope)
		: undefined;
	const reviewers = work.reviewers ?? [];
	const teams = work.requestedTeams ?? [];
	const ask = target?.href === undefined ? undefined : reviewNow;
	return (
		<Item data-agent-hidden render={<li />} variant="row" size="sm" className="items-start">
			<ItemContent className="min-w-0 basis-56 gap-1">
				<ItemTitle className="w-full min-w-0 font-medium">
					<ItemReference to={reference} level="rich" />
				</ItemTitle>
				{target && (
					<ItemDescription className="text-xs">
						<MetaRow
							captions={[
								teams.length > 0 && (
									<span key="teams">
										through <RefGroup items={teams.map((team) => team.reference)} level="named" />
									</span>
								),
								author && author.id !== viewerId && (
									<span key="author">
										by <ItemReference to={author.reference} level="named" />
									</span>
								),
								work.updatedAt && (
									<span key="updated">
										updated <RelativeTime value={work.updatedAt} />
									</span>
								),
							]}
						/>
					</ItemDescription>
				)}
			</ItemContent>
			{target && (work.checks !== undefined || reviewers.length > 0 || ask !== undefined) && (
				<ItemActions className="min-w-0 flex-wrap gap-3">
					<WorkCheck work={work} />
					{reviewers.length > 0 && <PeopleStack people={reviewers} />}
					{ask && (
						<Button
							pending={ask.asking}
							type="button"
							variant="outline"
							size="xs"
							onClick={ask.onReviewNow}
							aria-label={`${ask.asking ? "Requesting review…" : "Request review"} ${target.text}`}
						>
							<PlayIcon aria-hidden data-icon="inline-start" />
							{ask.asking ? "Requesting review…" : "Request review"}
						</Button>
					)}
				</ItemActions>
			)}
		</Item>
	);
}
