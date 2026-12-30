import { PlayIcon } from "lucide-react";
import type { ReactElement } from "react";
import type { WorkItem } from "@/api/types.gen";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent } from "@/components/ui/item";
import type { ItemLinks } from "@/integrations/define-integration";
import { useRefScope } from "@/integrations/items/ItemReference";
import { describeRef } from "@/integrations/items/ladder";
import { RefGroup } from "@/integrations/items/RefGroup";
import { WorkRow } from "@/integrations/items/WorkRow";
import { isAvailableReference } from "@/lib/item-reference";

export interface WorkItemRowProps extends Pick<ItemLinks, "itemLink"> {
	/** Why the work is in this list, where the list knows it: who asked, what failed. */
	reason?: ReactElement;
	work: WorkItem;
	/**
	 * "Request review" at the row's end, on work the reader may ask a review of; `asking` while the
	 * ask is on its way. Absent where no review can be asked for from here.
	 */
	reviewNow?: { onReviewNow: () => void; asking: boolean };
}

/** Open work as its tool shows it, with the reason it waits and the teams that were asked. */
export function WorkItemRow({ work, reviewNow, reason, itemLink }: WorkItemRowProps) {
	const { reference } = work;
	const scope = useRefScope();
	const target = isAvailableReference(reference)
		? describeRef(reference, "placed", scope)
		: undefined;
	const teams = work.requestedTeams ?? [];
	const ask = target?.href === undefined ? undefined : reviewNow;
	return (
		<Item data-agent-hidden render={<li />} variant="row" size="sm" className="items-start">
			<ItemContent className="min-w-[min(100%,24rem)]">
				<WorkRow
					item={work}
					itemLink={itemLink}
					aside={
						target &&
						(reason !== undefined || teams.length > 0) && (
							<MetaRow
								captions={[
									reason,
									teams.length > 0 && (
										<span key="teams">
											through <RefGroup items={teams.map((team) => team.reference)} level="named" />
										</span>
									),
								]}
							/>
						)
					}
				/>
			</ItemContent>
			{target && ask && (
				<ItemActions>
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
				</ItemActions>
			)}
		</Item>
	);
}
