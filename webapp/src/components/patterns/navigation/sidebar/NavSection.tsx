import { ChevronRight } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import {
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarMenuSub,
	useSidebar,
} from "@/components/ui/sidebar";

import { useSectionOpen } from "./use-section-open";

export interface NavSectionProps {
	label: string;
	icon: ReactNode;
	/** The current page is in the section. */
	active: boolean;
	/**
	 * In the icon-only sidebar nothing can unfold, so the section is a link to a landing page that
	 * reaches its entries.
	 */
	landingLink: ReactElement;
	children: ReactNode;
}

/**
 * A collapsible sidebar entry, composed from the `Collapsible` and `SidebarMenu*` primitives as
 * shadcn's collapsible sidebar does. The kit has no section component of its own.
 */
export function NavSection({ label, icon, active, landingLink, children }: NavSectionProps) {
	const [open, setOpen] = useSectionOpen(active);
	// On a phone the sidebar is a sheet with full labels, never icon-only.
	const { isMobile, state } = useSidebar();
	const collapsed = !isMobile && state === "collapsed";
	const entriesHidden = collapsed || !open;
	const name = <span>{label}</span>;
	// With its entries hidden, the section stands in for the current one. The landing link's own
	// match would cover its landing page only.
	const current = active && entriesHidden;
	const button = collapsed ? (
		<SidebarMenuButton tooltip={label} isActive={current} render={landingLink}>
			{icon}
			{name}
		</SidebarMenuButton>
	) : (
		<CollapsibleTrigger render={<SidebarMenuButton tooltip={label} isActive={current} />}>
			{icon}
			{name}
			<ChevronRight
				className="ms-auto shrink-0 text-muted-foreground group-aria-expanded/menu-button:rotate-90 motion-safe:transition-transform motion-safe:duration-150 motion-safe:ease-out rtl:rotate-180 rtl:group-aria-expanded/menu-button:rotate-90"
				aria-hidden
			/>
		</CollapsibleTrigger>
	);
	return (
		<Collapsible open={open} onOpenChange={setOpen} render={<SidebarMenuItem />}>
			{button}
			{/* Not rendered when folded to icons, where the landing link stands in for every entry. */}
			{!collapsed && (
				<CollapsibleContent>
					{/* Named, so a screen reader jumping by list hears which section it landed in. */}
					<SidebarMenuSub aria-label={label}>{children}</SidebarMenuSub>
				</CollapsibleContent>
			)}
		</Collapsible>
	);
}
