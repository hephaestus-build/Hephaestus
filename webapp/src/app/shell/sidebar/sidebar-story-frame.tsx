import type { Decorator } from "@storybook/react-vite";
import type { ReactNode } from "react";

import { Sidebar, SidebarProvider, useSidebar } from "@/components/ui/sidebar";
import { SIDEBAR_SHORTCUT } from "@/app/shell/keyboard-shortcuts";

/** Keep each section in the document flow. A fixed sidebar would cover the other examples in Docs. */
function SidebarFrame({ children }: { children: ReactNode }) {
	const { state, isMobile } = useSidebar();
	const folded = state === "collapsed" && !isMobile;
	return (
		<Sidebar
			collapsible="none"
			data-state={state}
			data-collapsible={folded ? "icon" : undefined}
			className="group h-auto max-w-full data-[collapsible=icon]:w-(--sidebar-width-icon)"
		>
			{children}
		</Sidebar>
	);
}

export const withSidebarFrame: Decorator = (Story, { parameters, viewMode }) => (
	<SidebarProvider
		shortcut={viewMode === "story" ? SIDEBAR_SHORTCUT.keys[0] : undefined}
		defaultOpen={parameters.sidebarCollapsed !== true}
		className="min-h-0"
	>
		<SidebarFrame>
			<Story />
		</SidebarFrame>
	</SidebarProvider>
);
