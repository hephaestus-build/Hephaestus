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
			value={({ itemId, itemType, hash, ...props }) => {
				// What the link points at inside the work belongs to the level, not to the page.
				const at = hash?.startsWith("at:") === true ? hash.slice(3) : undefined;
				return (
					<WorkLevelLink
						{...props}
						level={itemLevel(itemId, itemType)}
						levelSearch={{ at }}
						hash={at === undefined ? hash : undefined}
					/>
				);
			}}
		>
			{children}
		</WorkLinkTarget>
	);
}
