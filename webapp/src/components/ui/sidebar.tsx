import { definePrimitive } from "@ui-sdk/core";
import { createParts, mergeProps, renderElement, usePart } from "@ui-sdk/react/primitive";
import { useShortcut } from "@ui-sdk/react/shortcuts";
import { cva, type VariantProps } from "class-variance-authority";
import { PanelLeftIcon } from "lucide-react";
import type * as React from "react";
import { createContext, useContext, useRef, useState } from "react";

import { cn } from "cn";
import { buttonVariants } from "@/components/ui/button";
import { Drawer, DrawerContent, DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import type { ElementProps } from "@/components/ui/element-props";
import { Input } from "@/components/ui/input";
import { SCROLL_EDGES } from "@/components/ui/scroll-edges";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { useIsMobile } from "@/hooks/use-mobile";

/**
 * ⚠️ Diverges from the shadcn registry — `shadcn add sidebar` restores the following; re-apply.
 *
 * 1. `SidebarProvider` does not write the `sidebar_state` cookie: upstream sets it so a Next.js
 *    server render can read the open state, and nothing in this SPA reads it.
 * 2. The panel is a `<nav aria-label="Primary">`, where upstream renders a `<div>`: the sidebar is the
 *    app's main navigation, and a screen reader's landmark list had nothing to jump to (WCAG 2.2
 *    SC 1.3.1, 2.4.1). The mobile sheet's panel is the same landmark. Upstream report:
 *    https://github.com/shadcn-ui/ui/issues/11533
 * 3. The user-visible text is sentence case ("Toggle sidebar"), and the mobile sheet is named
 *    "Navigation" so it matches the "Close navigation" button in `AppSidebar`.
 * 4. The Cmd/Ctrl+B shortcut ignores a keystroke typed into an editable element: upstream calls
 *    `preventDefault` there too, which takes the key from the field, such as Ctrl+B that moves the
 *    cursor back one character on a Mac.
 */
const SIDEBAR_WIDTH = "17rem";
const SIDEBAR_WIDTH_ICON = "3rem";

interface SidebarContextProps {
	shortcut?: string;
	state: "expanded" | "collapsed";
	open: boolean;
	setOpen: (open: boolean) => void;
	openMobile: boolean;
	setOpenMobile: (open: boolean) => void;
	isMobile: boolean;
	toggleSidebar: () => void;
}

const SidebarContext = createContext<SidebarContextProps | null>(null);

/** Read both layouts inside SidebarProvider. Use `toggleSidebar` to target the active one. */
function useSidebar() {
	const context = useContext(SidebarContext);
	if (!context) {
		throw new Error("useSidebar must be used within a SidebarProvider.");
	}

	return context;
}

/** The active destination may represent several routes or a folded group.
 * Its visual highlight and its accessible state must follow the same match. */
const sidebarNavigation = definePrimitive({
	name: "sidebar-wrapper",
	options: { expanded: "boolean", onToggleSidebar: "callback" },
	state: ({ expanded }: { expanded: boolean; onToggleSidebar: () => void }) => ({ expanded }),
	sync: ({ expanded }) => ({ expanded }),
	api: ({ options }) => ({ press: () => options().onToggleSidebar() }),
	slots: (slot) => ({
		root: slot({}),
		trigger: slot({
			attrs: ({ expanded }) => ({ type: "button", "aria-expanded": expanded ? "true" : "false" }),
			press: ({ api }) => api.press(),
		}),
		destination: slot<{ active: boolean }>({
			props: { active: "boolean" },
			attrs: (_, { props }) => ({
				"data-active": props.active ? "" : undefined,
				"aria-current": props.active ? "page" : undefined,
			}),
		}),
	}),
	agent: { actions: ["press"] },
});
const sidebarParts = createParts(sidebarNavigation, {
	root: "div",
	trigger: "button",
	destination: "a",
});

/** Controls the desktop fold. The mobile sheet has its own open state. */
function SidebarProvider({
	shortcut,
	defaultOpen = true,
	open: openProp,
	onOpenChange,
	className,
	style,
	children,
	...props
}: React.ComponentProps<"div"> & {
	/** Page shortcut for the primary sidebar. Omit for embedded navigation. */
	shortcut?: string;
	defaultOpen?: boolean;
	open?: boolean;
	onOpenChange?: (open: boolean) => void;
}) {
	const isMobile = useIsMobile();
	const [openMobile, setOpenMobile] = useState(false);

	const [uncontrolledOpen, setUncontrolledOpen] = useState(defaultOpen);
	const open = openProp ?? uncontrolledOpen;
	function setOpen(next: boolean) {
		if (openProp === undefined) {
			setUncontrolledOpen(next);
		}
		onOpenChange?.(next);
	}

	function toggleSidebar() {
		if (isMobile) {
			setOpenMobile((current) => !current);
		} else {
			setOpen(!open);
		}
	}

	useShortcut(shortcut, toggleSidebar, { allowInInput: false });

	const state = open ? "expanded" : "collapsed";

	const contextValue: SidebarContextProps = {
		shortcut,
		state,
		open,
		setOpen,
		isMobile,
		openMobile,
		setOpenMobile,
		toggleSidebar,
	};

	return (
		<SidebarContext.Provider value={contextValue}>
			<sidebarParts.Root
				expanded={isMobile ? openMobile : open}
				onToggleSidebar={toggleSidebar}
				style={{
					"--sidebar-width": SIDEBAR_WIDTH,
					"--sidebar-width-icon": SIDEBAR_WIDTH_ICON,
					...style,
				}}
				className={cn(
					"group/sidebar-wrapper flex min-h-svh w-full pr-(--safe-right) pl-(--safe-left) has-data-[variant=inset]:bg-sidebar",
					className,
				)}
				{...props}
			>
				{children}
			</sidebarParts.Root>
		</SidebarContext.Provider>
	);
}

/**
 * **Use it** for navigation that stays available across pages in a workspace.
 * **Not for** related views on one page. Use Tabs.
 *
 * Wrap the navigation and page in SidebarProvider. Keep a SidebarTrigger on the page
 * and a close action inside the mobile sheet. For icon mode, supply a tooltip and
 * a text label for each link. Set `isActive` on the current destination.
 *
 * The [UI SDK drawer](https://ui-sdk.dev/docs/react/components/drawer) owns the mobile sheet, which a swipe also closes.
 * Pass the shell shortcut to SidebarProvider to toggle the navigation outside text fields.
 */
function Sidebar({
	side = "left",
	variant = "sidebar",
	collapsible = "offcanvas",
	className,
	children,
	dir,
	finalFocus,
	...props
}: React.ComponentProps<"div"> & {
	side?: "left" | "right";
	variant?: "sidebar" | "floating" | "inset";
	collapsible?: "offcanvas" | "icon" | "none";
	/** Where focus goes when the sheet of a phone closes. Without it, to the button that opened it. */
	finalFocus?: React.ComponentProps<typeof DrawerContent>["finalFocus"];
}) {
	const { isMobile, state, openMobile, setOpenMobile, shortcut } = useSidebar();
	const sheet = useRef<HTMLDivElement>(null);
	// The open sheet is modal and pauses page shortcuts, so the keys that opened it close it from there.
	useShortcut(isMobile && openMobile ? shortcut : null, () => setOpenMobile(false), {
		layer: sheet,
		allowInInput: false,
	});

	if (collapsible === "none") {
		return (
			<nav
				aria-label="Primary"
				data-slot="sidebar"
				dir={dir}
				className={cn(
					"flex h-full w-(--sidebar-width) flex-col bg-sidebar text-sidebar-foreground",
					className,
				)}
				{...props}
			>
				{children}
			</nav>
		);
	}

	if (isMobile) {
		return (
			<Drawer
				open={openMobile}
				onOpenChange={setOpenMobile}
				swipeDirection={side === "left" ? "left" : "right"}
			>
				<DrawerContent
					ref={sheet}
					// The panel, not its first link: a tap must not leave a focus ring on the logo.
					initialFocus="content"
					finalFocus={finalFocus}
					size="navigation"
					render={<div {...props} />}
					dir={dir}
					data-sidebar="sidebar"
					data-slot="sidebar"
					data-mobile="true"
					className={cn("bg-sidebar text-sidebar-foreground", className)}
				>
					<div className="sr-only">
						<DrawerTitle>Navigation</DrawerTitle>
						<DrawerDescription>Links to the pages of this app.</DrawerDescription>
					</div>
					<nav aria-label="Primary" className="flex h-full w-full flex-col">
						{children}
					</nav>
				</DrawerContent>
			</Drawer>
		);
	}

	return (
		<div
			className="group peer hidden text-sidebar-foreground md:block"
			data-state={state}
			data-collapsible={state === "collapsed" ? collapsible : ""}
			data-variant={variant}
			data-side={side}
			data-slot="sidebar"
		>
			<div
				data-slot="sidebar-gap"
				className={cn(
					"relative w-(--sidebar-width) bg-transparent transition-[width] duration-200 ease-out motion-reduce:transition-none",
					"group-data-[collapsible=offcanvas]:w-0",
					"group-data-[side=right]:rotate-180",
					variant === "floating" || variant === "inset"
						? "group-data-[collapsible=icon]:w-[calc(var(--sidebar-width-icon)+(--spacing(4)))]"
						: "group-data-[collapsible=icon]:w-(--sidebar-width-icon)",
				)}
			/>
			<div
				data-slot="sidebar-container"
				data-side={side}
				dir={dir}
				className={cn(
					"fixed inset-y-0 z-10 hidden h-svh w-(--sidebar-width) transition-[left,right,width] duration-200 ease-out data-[side=left]:left-(--safe-left) data-[side=left]:group-data-[collapsible=offcanvas]:left-[calc(var(--sidebar-width)*-1)] data-[side=right]:right-(--safe-right) data-[side=right]:group-data-[collapsible=offcanvas]:right-[calc(var(--sidebar-width)*-1)] motion-reduce:transition-none md:flex",
					// Adjust the padding for floating and inset variants.
					variant === "floating" || variant === "inset"
						? "p-2 group-data-[collapsible=icon]:w-[calc(var(--sidebar-width-icon)+(--spacing(4))+2px)]"
						: "group-data-[collapsible=icon]:w-(--sidebar-width-icon) group-data-[side=left]:border-r group-data-[side=right]:border-l",
					className,
				)}
				{...props}
			>
				<nav
					aria-label="Primary"
					data-sidebar="sidebar"
					data-slot="sidebar-inner"
					className="flex size-full flex-col bg-sidebar group-data-[collapsible=offcanvas]:invisible group-data-[variant=floating]:rounded-lg group-data-[variant=floating]:shadow-sm group-data-[variant=floating]:ring-1 group-data-[variant=floating]:ring-sidebar-border"
				>
					{children}
				</nav>
			</div>
		</div>
	);
}

/**
 * Toggle the panel for the current viewport. Call `preventDefault()` in `onClick` to cancel.
 * Children replace the icon, such as the product mark that becomes the icon in a folded sidebar.
 */
function SidebarTrigger({ className, children, ...props }: React.ComponentProps<"button">) {
	return (
		<sidebarParts.Trigger
			data-sidebar="trigger"
			tabIndex={0}
			className={cn(
				buttonVariants({ variant: "quiet", size: "icon-sm" }),
				// An open sidebar is the usual state, so the button that closes it wears no pressed fill.
				"hover:bg-sidebar-accent aria-expanded:bg-transparent aria-expanded:text-muted-foreground aria-expanded:hover:bg-sidebar-accent aria-expanded:hover:text-foreground",
				className,
			)}
			{...props}
		>
			{children ?? <PanelLeftIcon aria-hidden className="rtl:-scale-x-100" />}
			<span className="sr-only">Toggle sidebar</span>
		</sidebarParts.Trigger>
	);
}

/**
 * A pointer target on the panel edge. Include a SidebarTrigger for keyboard users, who do not reach
 * this one. A phone has no edge to press.
 */
function SidebarRail({ className, onClick, ...props }: React.ComponentProps<"button">) {
	const { isMobile, state, toggleSidebar } = useSidebar();
	if (isMobile) {
		return null;
	}
	const label = state === "collapsed" ? "Open the sidebar" : "Fold the sidebar";

	return (
		<button
			// ⚠️ Diverges from the shadcn registry: `type="button"`, so a rail inside a form does not submit it.
			type="button"
			data-sidebar="rail"
			data-slot="sidebar-rail"
			aria-label={label}
			tabIndex={-1}
			onClick={(event) => {
				onClick?.(event);
				if (!event.defaultPrevented) {
					toggleSidebar();
				}
			}}
			title={label}
			className={cn(
				"visible absolute inset-y-0 z-20 hidden w-4 transition-colors group-data-[side=left]:-right-4 group-data-[side=right]:left-0 after:absolute after:inset-y-0 after:start-1/2 after:w-[2px] hover:after:bg-foreground/25 sm:flex ltr:-translate-x-1/2 rtl:-translate-x-1/2",
				"in-data-[side=left]:cursor-w-resize in-data-[side=right]:cursor-e-resize",
				"[[data-side=left][data-state=collapsed]_&]:cursor-e-resize [[data-side=right][data-state=collapsed]_&]:cursor-w-resize",
				"group-data-[collapsible=offcanvas]:translate-x-0 group-data-[collapsible=offcanvas]:after:left-full hover:group-data-[collapsible=offcanvas]:bg-sidebar",
				"[[data-side=left][data-collapsible=offcanvas]_&]:-right-2",
				"[[data-side=right][data-collapsible=offcanvas]_&]:-left-2",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * ⚠️ Diverges from the shadcn registry: the inset is layout-only. Route layouts own the main
 * landmark so global footers can remain outside it.
 */
function SidebarInset({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sidebar-inset"
			className={cn(
				"relative flex w-full min-w-0 flex-1 flex-col bg-background pb-(--safe-bottom) md:peer-data-[variant=inset]:m-2 md:peer-data-[variant=inset]:ms-0 md:peer-data-[variant=inset]:rounded-xl md:peer-data-[variant=inset]:shadow-sm md:peer-data-[variant=inset]:peer-data-[state=collapsed]:ms-2",
				className,
			)}
			{...props}
		/>
	);
}

/** A compact field for filtering navigation. Provide a label or an accessible name. */
function SidebarInput({ className, ...props }: React.ComponentProps<typeof Input>) {
	return (
		<Input
			data-sidebar="input"
			className={cn("h-8 w-full bg-background shadow-none", className)}
			{...props}
		/>
	);
}

/**
 * Place persistent controls above the scrolling SidebarContent. Its last control, such as the workspace
 * switcher, heads the first group, so only that group's own space lies between them.
 */
function SidebarHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sidebar-header"
			data-sidebar="header"
			className={cn("flex flex-col gap-2 px-2 pt-2 empty:hidden", className)}
			{...props}
		/>
	);
}

/** Keep account or workspace actions below the scrolling SidebarContent. */
function SidebarFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sidebar-footer"
			data-sidebar="footer"
			className={cn("flex flex-col gap-2 border-t border-sidebar-border p-2", className)}
			{...props}
		/>
	);
}

/** Divide adjacent sections without adding a menu item. */
function SidebarSeparator({ className, ...props }: React.ComponentProps<typeof Separator>) {
	return (
		<Separator
			data-sidebar="separator"
			className={cn("mx-2 w-auto bg-sidebar-border", className)}
			{...props}
		/>
	);
}

/** The scrolling region between header and footer. Place navigation groups here. */
function SidebarContent({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sidebar-content"
			data-sidebar="content"
			className={cn(
				SCROLL_EDGES,
				"flex min-h-0 flex-1 [scrollbar-width:thin] flex-col overflow-x-hidden overflow-y-auto overscroll-contain",
				className,
			)}
			{...props}
		/>
	);
}

/** Group related destinations under an optional SidebarGroupLabel. */
function SidebarGroup({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sidebar-group"
			data-sidebar="group"
			className={cn("relative flex w-full min-w-0 flex-col px-2 py-1.5", className)}
			{...props}
		/>
	);
}

/**
 * A section caption. In icon mode a short line takes its place at the same height, so the entries
 * below it do not move. Keep interactive controls outside it.
 */
function SidebarGroupLabel({
	className,
	render,
	children,
	...props
}: ElementProps<"div"> & React.ComponentProps<"div">) {
	return renderElement(
		"div",
		mergeProps(
			{
				"data-slot": "sidebar-group-label",
				"data-sidebar": "group-label",
				className: cn(
					"relative flex h-7 shrink-0 items-center overflow-hidden rounded-md px-2 text-xs font-medium whitespace-nowrap text-muted-foreground ring-sidebar-ring outline-hidden after:absolute after:inset-x-2 after:h-px after:bg-sidebar-border after:opacity-0 after:transition-opacity after:duration-150 group-data-[collapsible=icon]:after:opacity-100 focus-visible:ring-2 motion-reduce:after:transition-none",
					className,
				),
				children: (
					<span className="transition-opacity duration-150 group-data-[collapsible=icon]:opacity-0 motion-reduce:transition-none">
						{children}
					</span>
				),
			},
			props,
		),
		render,
	);
}

/** Wrap the section body separately from its label so it can fold independently. */
function SidebarGroupContent({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sidebar-group-content"
			data-sidebar="group-content"
			className={cn("w-full text-sm", className)}
			{...props}
		/>
	);
}

/** A list of destinations. Put each button or link in a SidebarMenuItem. */
function SidebarMenu({ className, ...props }: React.ComponentProps<"ul">) {
	return (
		<ul
			data-slot="sidebar-menu"
			data-sidebar="menu"
			className={cn("flex w-full min-w-0 flex-col gap-0.5", className)}
			{...props}
		/>
	);
}

/** Keep a button and its optional badge or nested list in the same row container. */
function SidebarMenuItem({ className, ...props }: React.ComponentProps<"li">) {
	return (
		<li
			data-slot="sidebar-menu-item"
			data-sidebar="menu-item"
			className={cn("relative", className)}
			{...props}
		/>
	);
}

const sidebarMenuButtonVariants = cva(
	"peer/menu-button group/menu-button flex w-full items-center gap-2 overflow-hidden rounded-md p-2 text-start text-sm ring-sidebar-ring outline-hidden transition-[width,height,padding,background-color,color] duration-150 ease-out group-data-[collapsible=icon]:size-8! group-data-[collapsible=icon]:p-2! hover:bg-sidebar-accent hover:text-sidebar-accent-foreground focus-visible:ring-2 active:bg-sidebar-accent active:text-sidebar-accent-foreground disabled:pointer-events-none disabled:opacity-50 in-[li:has([data-sidebar=menu-badge])]:pe-8 aria-disabled:pointer-events-none aria-disabled:opacity-50 motion-reduce:transition-none data-open:hover:bg-sidebar-accent data-open:hover:text-sidebar-accent-foreground data-active:bg-warm data-active:font-medium data-active:text-warm-foreground data-active:hover:bg-warm [&_svg]:size-4 [&_svg]:shrink-0 [&>span:last-child]:truncate motion-safe:[&>svg:first-child]:transition-[color,scale] motion-safe:[&>svg:first-child]:duration-150 motion-safe:[&>svg:first-child]:ease-out motion-safe:active:[&>svg:first-child]:scale-90 data-active:[&>svg:first-child]:text-highlight",
	{
		variants: {
			variant: {
				default: "hover:bg-sidebar-accent hover:text-sidebar-accent-foreground",
				// ⚠️ Diverges from the shadcn registry: the 1px edge is a ring, not upstream's arbitrary
				// `shadow-[0_0_0_1px_…]`, so `focus-visible:ring-2` replaces it instead of stacking on it.
				outline:
					"bg-background ring-1 ring-sidebar-border hover:bg-sidebar-accent hover:text-sidebar-accent-foreground hover:ring-sidebar-accent focus-visible:ring-sidebar-ring",
			},
			size: {
				// The gap puts the name on the column of the `lg` rows, whose picture is wider than an icon.
				default:
					"min-h-8 gap-3 py-1.5 text-sm group-data-[collapsible=icon]:min-h-8! pointer-coarse:min-h-10",
				sm: "h-7 text-xs",
				// A row that a 24 px picture leads. Its centre keeps the column of the icons, open and folded.
				// Folded, it keeps its height, so that what follows it does not move.
				lg: "h-10 ps-1 text-sm group-data-[collapsible=icon]:h-10! group-data-[collapsible=icon]:p-1! pointer-coarse:h-11 pointer-coarse:group-data-[collapsible=icon]:h-11!",
			},
		},
		defaultVariants: {
			variant: "default",
			size: "default",
		},
	},
);

/** Use `render` for links and `isActive` for the current route. The tooltip appears in icon mode. */
function SidebarMenuButton({
	render,
	isActive = false,
	variant = "default",
	size = "default",
	tooltip,
	className,
	...props
}: ElementProps<"button"> &
	React.ComponentProps<"button"> & {
		isActive?: boolean;
		tooltip?: string | React.ComponentProps<typeof TooltipContent>;
	} & VariantProps<typeof sidebarMenuButtonVariants>) {
	const { isMobile, state } = useSidebar();
	const button = usePart(
		sidebarNavigation,
		"destination",
		{ active: isActive },
		mergeProps(
			{
				"data-sidebar": "menu-button",
				"data-size": size,
				// Safari otherwise skips buttons in the default Tab order.
				tabIndex: render === undefined ? 0 : undefined,
				className: cn(sidebarMenuButtonVariants({ variant, size }), className),
			},
			{ ...props, render },
		),
		"button",
	);

	if (tooltip === undefined || button === null) {
		return button;
	}

	// The same elements whether the sidebar is folded or not, so folding it with focus on the button
	// keeps the focus. The content mounts only while folded: mounted, it would describe the button by
	// the label it already shows. UI SDK still points a disabled tooltip's trigger at that content,
	// so the references go while the sidebar is expanded.
	const folded = state === "collapsed" && !isMobile;
	const tooltipProps = typeof tooltip === "string" ? { children: tooltip } : tooltip;
	return (
		<Tooltip disabled={!folded}>
			<TooltipTrigger
				render={(triggerProps) =>
					renderElement(
						"button",
						folded
							? triggerProps
							: { ...triggerProps, "aria-describedby": undefined, "aria-labelledby": undefined },
						button,
					)
				}
			/>
			{folded && <TooltipContent side="right" align="center" {...tooltipProps} />}
		</Tooltip>
	);
}

/** Place the count after the row button. Include essential counts in the accessible name. */
function SidebarMenuBadge({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="sidebar-menu-badge"
			data-sidebar="menu-badge"
			className={cn(
				"pointer-events-none absolute end-1 flex h-5 min-w-5 items-center justify-center rounded-full bg-muted px-1.5 text-xs font-medium text-muted-foreground tabular-nums select-none group-data-[collapsible=icon]:hidden peer-hover/menu-button:text-sidebar-accent-foreground peer-data-[size=default]/menu-button:top-1.5 peer-data-[size=lg]/menu-button:top-2.5 peer-data-[size=sm]/menu-button:top-1 peer-data-active/menu-button:bg-background peer-data-active/menu-button:text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** Reserve space while a row loads. Announce loading on the containing region. */
function SidebarMenuSkeleton({
	className,
	showIcon = false,
	...props
}: React.ComponentProps<"div"> & {
	showIcon?: boolean;
}) {
	return (
		<div
			aria-hidden="true"
			data-slot="sidebar-menu-skeleton"
			data-sidebar="menu-skeleton"
			className={cn("flex h-8 items-center gap-3 rounded-md px-2 *:bg-sidebar-border", className)}
			{...props}
		>
			{showIcon && <Skeleton className="size-4 rounded-md" data-sidebar="menu-skeleton-icon" />}
			<Skeleton
				className="h-4 max-w-3/4 flex-1 group-data-[collapsible=icon]:hidden"
				data-sidebar="menu-skeleton-text"
			/>
		</div>
	);
}

/** Nest child destinations inside the parent item. They disappear in icon mode. */
function SidebarMenuSub({ className, ...props }: React.ComponentProps<"ul">) {
	return (
		<ul
			data-slot="sidebar-menu-sub"
			data-sidebar="menu-sub"
			className={cn(
				"mx-3.5 flex min-w-0 translate-x-px flex-col gap-1 border-s border-sidebar-border px-2.5 py-0.5 group-data-[collapsible=icon]:hidden rtl:-translate-x-px",
				className,
			)}
			{...props}
		/>
	);
}

/** Wrap each child destination in a separate list item. */
function SidebarMenuSubItem({ className, ...props }: React.ComponentProps<"li">) {
	return (
		<li
			data-slot="sidebar-menu-sub-item"
			data-sidebar="menu-sub-item"
			className={cn("group/menu-sub-item relative", className)}
			{...props}
		/>
	);
}

/** Link to a child route. Supply `href` or pass a router link to `render`. */
function SidebarMenuSubButton({
	render,
	size = "md",
	isActive = false,
	className,
	...props
}: ElementProps<"a"> &
	React.ComponentProps<"a"> & {
		size?: "sm" | "md";
		isActive?: boolean;
	}) {
	return usePart(
		sidebarNavigation,
		"destination",
		{ active: isActive },
		mergeProps(
			{
				"data-sidebar": "menu-sub-button",
				"data-size": size,

				className: cn(
					"flex h-7 min-w-0 -translate-x-px items-center gap-2 overflow-hidden rounded-md px-2 text-sidebar-foreground ring-sidebar-ring outline-hidden group-data-[collapsible=icon]:hidden hover:bg-sidebar-accent hover:text-sidebar-accent-foreground focus-visible:ring-2 active:bg-sidebar-accent active:text-sidebar-accent-foreground disabled:pointer-events-none disabled:opacity-50 aria-disabled:pointer-events-none aria-disabled:opacity-50 data-[size=md]:text-sm data-[size=sm]:text-xs motion-safe:transition-colors motion-safe:duration-150 rtl:translate-x-px data-active:bg-warm data-active:font-medium data-active:text-warm-foreground data-active:hover:bg-warm [&>span:last-child]:truncate [&>svg]:size-4 [&>svg]:shrink-0 [&>svg]:text-sidebar-accent-foreground",
					className,
				),
			},
			{ ...props, render },
		),
		"a",
	);
}

export {
	Sidebar,
	SidebarContent,
	SidebarFooter,
	SidebarGroup,
	SidebarGroupContent,
	SidebarGroupLabel,
	SidebarHeader,
	SidebarInput,
	SidebarInset,
	SidebarMenu,
	SidebarMenuBadge,
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarMenuSkeleton,
	SidebarMenuSub,
	SidebarMenuSubButton,
	SidebarMenuSubItem,
	SidebarProvider,
	SidebarRail,
	SidebarSeparator,
	SidebarTrigger,
	useSidebar,
};
