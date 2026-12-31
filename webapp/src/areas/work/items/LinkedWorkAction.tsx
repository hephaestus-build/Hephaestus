import { Link2Icon } from "lucide-react";
import type { WorkItem } from "@/api/types.gen";
import { WorkLink } from "@/components/patterns/details/WorkLink";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { refText } from "@/integrations/items/ladder";
import { typeOfReference } from "@/integrations/registry";
import { isVisibleReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

interface LinkedWorkActionProps {
	item: {
		itemId?: string | null;
		hasLinkedWork?: boolean;
		work?: Pick<WorkItem, "reference">;
	};
}

/** The Activity group and the provider number cannot identify the item in this workspace. */
export function LinkedWorkAction({ item }: LinkedWorkActionProps) {
	const { work, itemId, hasLinkedWork } = item;
	if (hasLinkedWork !== true || !hasText(itemId) || !isVisibleReference(work?.reference)) {
		return null;
	}
	return (
		<Tooltip>
			<TooltipTrigger
				render={
					<InlineLink
						data-agent-hidden
						render={<WorkLink itemId={itemId} itemType={typeOfReference(work.reference)} />}
						className="inline-grid size-8 place-items-center"
						aria-label={`Linked work for ${refText(work.reference, "placed")}`}
					/>
				}
			>
				<Link2Icon aria-hidden className="size-4" />
			</TooltipTrigger>
			<TooltipContent>Linked work</TooltipContent>
		</Tooltip>
	);
}
