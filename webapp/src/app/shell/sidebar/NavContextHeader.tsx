import { ArrowLeft } from "lucide-react";
import type { ReactElement } from "react";

import { SidebarMenu, SidebarMenuButton, SidebarMenuItem } from "@/components/ui/sidebar";

export interface NavContextHeaderProps {
	title: string;
	backLink: ReactElement;
}

/**
 * The head of a second sidebar, such as instance administration: its name and the link back out.
 *
 * **Use it** at the top of a sidebar that replaces the workspace navigation.
 * **Not for** the workspace navigation itself: that has `WorkspaceSwitcher` in the same place.
 *
 * It takes the place and the height of the workspace switcher, so the entries below do not move.
 */
export function NavContextHeader({ title, backLink }: NavContextHeaderProps) {
	return (
		<SidebarMenu>
			<SidebarMenuItem className="flex min-h-10 items-center pointer-coarse:min-h-11">
				<SidebarMenuButton render={backLink} tooltip={title}>
					<ArrowLeft aria-hidden className="rtl:rotate-180" />
					<span className="font-semibold">{title}</span>
				</SidebarMenuButton>
			</SidebarMenuItem>
		</SidebarMenu>
	);
}
