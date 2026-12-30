import { Link2Icon } from "lucide-react";
import type { WorkItem } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { refText } from "@/integrations/items/ladder";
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
						render={<DetailStackLink entry={{ kind: "item", id: itemId }} />}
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
