import type { ReactNode } from "react";

import { WorkLinkTarget } from "@/components/patterns/details/WorkLink";
import { itemLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";

/**
 * On Work a link to work opens the item's level over the page, from a row of the page and from
 * inside a level. It wraps both scopes with their `WorkLevels`.
 */
export function WorkItemLinks({ children }: { children: ReactNode }) {
	return (
		<WorkLinkTarget
			value={({ itemId, hash, ...props }) => (
				<WorkLevelLink {...props} level={itemLevel(itemId)} hash={hash} />
			)}
		>
			{children}
		</WorkLinkTarget>
	);
}
