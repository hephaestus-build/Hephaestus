import type { ReactNode, Ref } from "react";

import { cn } from "cn";
import { SidebarInset, SidebarProvider } from "@/components/ui/sidebar";
import { SIDEBAR_SHORTCUT } from "@/app/shell/keyboard-shortcuts";

export interface AppShellProps {
	/** Absent for a reader who is not signed in. */
	sidebar?: ReactNode;
	/** The button that opens the sidebar on a phone, or the public header without a sidebar. */
	header: ReactNode;
	/** The public footer. A signed-in reader finds its links under Help. */
	footer?: ReactNode;
	sidebarOpen: boolean;
	onSidebarOpenChange: (open: boolean) => void;
	/**
	 * The page scrolls inside itself, such as the conversation: its own scroller follows new messages,
	 * which it cannot do while the page grows past the window.
	 */
	fullscreen?: boolean;
	mainRef?: Ref<HTMLElement>;
	children: ReactNode;
}

/**
 * The frame around each page: the sidebar and the page. `AppShell.stories.tsx` says when to use it,
 * because its examples render a harness and not this component alone.
 */
export function AppShell({
	sidebar,
	header,
	footer,
	sidebarOpen,
	onSidebarOpenChange,
	fullscreen = false,
	mainRef,
	children,
}: AppShellProps) {
	return (
		<SidebarProvider
			shortcut={sidebar === undefined ? undefined : SIDEBAR_SHORTCUT.keys[0]}
			open={sidebarOpen}
			onOpenChange={onSidebarOpenChange}
		>
			{sidebar}
			<SidebarInset
				className={cn("mr-[var(--right-sidebar-width,0)] min-w-0", fullscreen && "h-svh")}
			>
				{header}
				<main
					ref={mainRef}
					id="main-content"
					tabIndex={-1}
					// On a phone, what stands or sticks at the top makes room for the navigation button. A notice
					// above the title puts the button on a line of its own.
					className={cn(
						"flex min-h-0 flex-1 flex-col",
						"peer-data-[slot=phone-navigation]/phone-navigation:[--navigation-button-inset:2.5rem]",
						"peer-data-[slot=phone-navigation]/phone-navigation:not-has-data-[slot=page-notice]:[--title-line-height:2.75rem]",
						"peer-data-[slot=phone-navigation]/phone-navigation:not-has-data-[slot=page-notice]:[--title-line-inset:2.5rem]",
					)}
				>
					{children}
				</main>
				{footer}
			</SidebarInset>
		</SidebarProvider>
	);
}
