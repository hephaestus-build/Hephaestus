import { PlayIcon } from "lucide-react";
import type { ReactElement } from "react";
import type { WorkItem } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent } from "@/components/ui/item";
import type { ItemLinks } from "@/integrations/define-integration";
import { RefGroup, useRefScope } from "@/integrations/items/ItemReference";
import { describeRef } from "@/integrations/items/ladder";
import { WorkCheck } from "@/integrations/items/WorkCheck";
import { useArtwork } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { PeopleStack } from "./PeopleStack";
import { WorkRowContent } from "./WorkRowContent";

export interface WorkItemRowProps extends Pick<ItemLinks, "itemLink"> {
	reason?: ReactElement;
	work: WorkItem;
	/**
	 * "Request review" at the row's end, on work the reader may ask a review of; `asking` while the
	 * ask is on its way. Absent where no review can be asked for from here.
	 */
	reviewNow?: { onReviewNow: () => void; asking: boolean };
}

/** Reviewer verdicts, team requests and checks are independent of the work’s lifecycle. */
export function WorkItemRow({ work, reviewNow, reason, itemLink }: WorkItemRowProps) {
	const { reference } = work;
	const scope = useRefScope();
	const target = isAvailableReference(reference)
		? describeRef(reference, "placed", scope)
		: undefined;
	const artwork = useArtwork(target?.to.origin.provider);
	const decision =
		work.reviewDecision && artwork?.state?.("scm.review_decision", work.reviewDecision);
	const reviewers = work.reviewers ?? [];
	const teams = work.requestedTeams ?? [];
	const ask = target?.href === undefined ? undefined : reviewNow;
	return (
		<Item data-agent-hidden render={<li />} variant="row" size="sm" className="items-start">
			<ItemContent className="min-w-[min(100%,24rem)] gap-1">
				<WorkRowContent
					itemLink={itemLink}
					work={work}
					captions={
						target
							? [
									reason ??
										(decision && (
											<span key="decision" className="inline-flex items-center gap-1">
												<decision.icon size={14} className={decision.ink} />
												{decision.label}
											</span>
										)),
									teams.length > 0 && (
										<span key="teams">
											through <RefGroup items={teams.map((team) => team.reference)} level="named" />
										</span>
									),
									!reason && work.updatedAt && (
										<span key="updated">
											updated <RelativeTime value={work.updatedAt} />
										</span>
									),
								]
							: []
					}
				/>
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
