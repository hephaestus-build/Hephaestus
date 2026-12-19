import type { Decorator } from "@storybook/react-vite";

import { SidebarProvider } from "@/components/ui/sidebar";

/** Puts a sidebar section on the sidebar's own surface, so its story is judged against the background it ships on.
 * `parameters.sidebarCollapsed` folds it to icons: a second provider would register the sidebar's shortcut twice. */
export const withSidebarFrame: Decorator = (Story, { parameters }) => (
	<div className="w-64 rounded-lg border border-border bg-sidebar p-2">
		<SidebarProvider defaultOpen={parameters.sidebarCollapsed !== true} className="min-h-0">
			<Story />
		</SidebarProvider>
	</div>
);
