import { ArrowLeft } from "lucide-react";
import type { ReactElement } from "react";

import { SidebarMenu, SidebarMenuButton, SidebarMenuItem } from "@/components/ui/sidebar";

export interface NavContextHeaderProps {
	title: string;
	backLink: ReactElement;
}

/** Names a second sidebar and leads back out of it. It takes the place and the height of the workspace switcher. */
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
