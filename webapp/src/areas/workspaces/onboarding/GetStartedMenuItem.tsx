import { Link } from "@tanstack/react-router";
import { ListChecksIcon } from "lucide-react";

import { DropdownMenuItem } from "@/components/ui/dropdown-menu";
import { GET_STARTED_ID } from "@/lib/get-started-id";
import { PAGE_LABELS } from "@/lib/navigation-labels";

export interface GetStartedMenuItemProps {
	workspaceSlug: string;
	done: number;
	total: number;
}

/** The way back to Get started in the help menu, also after the reader put its card away. */
export function GetStartedMenuItem({ workspaceSlug, done, total }: GetStartedMenuItemProps) {
	return (
		<DropdownMenuItem
			value={GET_STARTED_ID}
			render={
				<Link to="/w/$workspaceSlug/onboarding" params={{ workspaceSlug }} hash={GET_STARTED_ID} />
			}
		>
			<ListChecksIcon aria-hidden />
			<span>{PAGE_LABELS["get-started"]}</span>
			<span className="ms-auto text-xs text-muted-foreground tabular-nums">
				{`${done} of ${total}`}
			</span>
		</DropdownMenuItem>
	);
}
