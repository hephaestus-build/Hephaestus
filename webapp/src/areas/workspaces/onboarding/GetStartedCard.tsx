import { ListChecksIcon, XIcon } from "lucide-react";
import type { ReactElement } from "react";

import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Progress } from "@/components/ui/progress";
import { SidebarMenu, SidebarMenuButton, SidebarMenuItem } from "@/components/ui/sidebar";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { PAGE_LABELS } from "@/lib/navigation-labels";

export interface GetStartedCardProps {
	done: number;
	total: number;
	/** The step that comes next, such as "Choose how AI works for you". */
	next?: string;
	/** The page with every step. */
	pageLink: ReactElement;
	/** Puts the card away. Help still leads to the page. */
	onHide: () => void;
}

/** The first steps of a new member, in the sidebar until they are done or put away. */
export function GetStartedCard({ done, total, next, pageLink, onHide }: GetStartedCardProps) {
	const focusPage = useFocusOnLeave("main-content");
	const count = `${done} of ${total}`;
	return (
		<>
			<div className="relative grid gap-2 rounded-lg border bg-background p-3 text-sm group-data-[collapsible=icon]:hidden">
				<div className="flex h-5 items-center gap-2">
					{/* The link covers the card, so all of it is one target. */}
					<InlineLink render={pageLink} tone="action" className="after:absolute after:inset-0">
						{PAGE_LABELS["get-started"]}
					</InlineLink>
					<span className="text-xs text-muted-foreground tabular-nums">{count}</span>
					<Button
						ref={focusPage}
						variant="quiet"
						size="icon-xs"
						aria-label="Hide Get started"
						className="relative z-10 ms-auto -me-1.5 pointer-coarse:before:absolute pointer-coarse:before:-inset-2.5"
						onClick={onHide}
					>
						<XIcon aria-hidden />
					</Button>
				</div>
				<Progress aria-label="Steps done" value={done} max={total} getValueLabel={() => count} />
				{next !== undefined && (
					<p className="text-xs text-pretty text-muted-foreground">Next: {next}</p>
				)}
			</div>
			<SidebarMenu className="hidden group-data-[collapsible=icon]:flex">
				<SidebarMenuItem>
					<SidebarMenuButton tooltip={`${PAGE_LABELS["get-started"]}, ${count}`} render={pageLink}>
						<ListChecksIcon aria-hidden />
						<span>{PAGE_LABELS["get-started"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
			</SidebarMenu>
		</>
	);
}
