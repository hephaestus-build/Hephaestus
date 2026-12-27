import {
	ActivityIcon,
	ArchiveIcon,
	BellIcon,
	BookOpenIcon,
	EllipsisIcon,
	FolderIcon,
	InboxIcon,
	InfoIcon,
	LockKeyholeIcon,
	PanelRightIcon,
	Undo2Icon,
} from "lucide-react";
import { useState } from "react";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";

import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
	AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import {
	Breadcrumb,
	BreadcrumbItem,
	BreadcrumbLink,
	BreadcrumbList,
	BreadcrumbPage,
	BreadcrumbSeparator,
} from "@/components/ui/breadcrumb";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import {
	Command,
	CommandEmpty,
	CommandInput,
	CommandItem,
	CommandItemText,
	CommandList,
} from "@/components/ui/command";
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";
import {
	DropdownMenu,
	DropdownMenuCheckboxItem,
	DropdownMenuContent,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { HoverCard, HoverCardContent, HoverCardTrigger } from "@/components/ui/hover-card";
import {
	Pagination,
	PaginationItem,
	PaginationLink,
	PaginationList,
	PaginationNext,
	PaginationPrevious,
} from "@/components/ui/pagination";
import {
	Popover,
	PopoverClose,
	PopoverContent,
	PopoverDescription,
	PopoverHeader,
	PopoverTitle,
	PopoverTrigger,
} from "@/components/ui/popover";
import { ScrollArea } from "@/components/ui/scroll-area";
import {
	Sheet,
	SheetBody,
	SheetClose,
	SheetContent,
	SheetDescription,
	SheetFooter,
	SheetHeader,
	SheetTitle,
	SheetTrigger,
} from "@/components/ui/sheet";
import { SidebarMenu, SidebarMenuItem, SidebarMenuSubButton } from "@/components/ui/sidebar";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { PracticeDrawerExample } from "./PracticeDrawerExample";

import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { toast } from "@/lib/toast";

function ShareDraft() {
	const [shared, setShared] = useState(false);
	const [open, setOpen] = useState(false);
	return (
		<AlertDialog open={open} onOpenChange={setOpen}>
			<AlertDialogTrigger render={<Button size="sm" variant="outline" />}>
				{shared ? <Undo2Icon aria-hidden /> : <FolderIcon aria-hidden />}
				{shared ? "Stop sharing" : "Share draft"}
			</AlertDialogTrigger>
			<AlertDialogContent size="sm">
				<AlertDialogHeader>
					<AlertDialogTitle>
						{shared ? "Stop sharing this draft?" : "Share this draft?"}
					</AlertDialogTitle>
					<AlertDialogDescription>
						{shared
							? "Only you will have access."
							: "Everyone in the workspace will be able to read it."}
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel>Cancel</AlertDialogCancel>
					<AlertDialogAction
						onClick={() => {
							setShared(!shared);
							setOpen(false);
						}}
					>
						{shared ? "Stop sharing" : "Share"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}

function InboxNavigation() {
	const [active, setActive] = useState("Inbox");
	return (
		<div className="w-full max-w-56 rounded-lg bg-sidebar p-2 text-sidebar-foreground">
			<SidebarMenu aria-label="Messages">
				{(
					[
						["Inbox", InboxIcon],
						["Activity", ActivityIcon],
						["Archive", ArchiveIcon],
					] as const
				).map(([label, Icon]) => (
					<SidebarMenuItem key={label}>
						<SidebarMenuSubButton
							render={
								<button
									type="button"
									aria-label={active === label ? `${label} (current)` : label}
									onClick={() => setActive(label)}
								/>
							}
							isActive={active === label}
						>
							<Icon aria-hidden />
							<span>{label}</span>
						</SidebarMenuSubButton>
					</SidebarMenuItem>
				))}
			</SidebarMenu>
		</div>
	);
}

export const navigationPreviews = {
	"Alert Dialog": <ShareDraft />,
	Breadcrumb: (
		<Breadcrumb aria-label="Component path">
			<BreadcrumbList>
				<BreadcrumbItem>
					<BreadcrumbLink target="_top" href="./?path=/docs/design-system-library--docs">
						Library
					</BreadcrumbLink>
				</BreadcrumbItem>
				<BreadcrumbSeparator />
				<BreadcrumbItem>
					<BreadcrumbPage>Navigation</BreadcrumbPage>
				</BreadcrumbItem>
			</BreadcrumbList>
		</Breadcrumb>
	),
	Collapsible: (
		<Collapsible className="max-w-60">
			<CollapsibleSummary>Changed files</CollapsibleSummary>
			<CollapsibleContent>
				<ul className="mt-1 space-y-1 font-mono text-xs">
					<li>app.ts</li>
					<li>app.test.ts</li>
				</ul>
			</CollapsibleContent>
		</Collapsible>
	),
	Command: (
		<div className="w-full max-w-72 overflow-hidden rounded-xl border">
			<Command
				autoHighlight={false}
				onAction={(value) => {
					toast.success(`Moved to ${value}.`);
				}}
			>
				<CommandInput aria-label="Find a folder" placeholder="Move to…" />
				<CommandEmpty>No matching folders.</CommandEmpty>
				<CommandList aria-label="Folders">
					<CommandItem value="Inbox" label="Inbox">
						<InboxIcon aria-hidden />
						<CommandItemText>Inbox</CommandItemText>
					</CommandItem>
					<CommandItem value="Archive" label="Archive">
						<ArchiveIcon aria-hidden />
						<CommandItemText>Archive</CommandItemText>
					</CommandItem>
				</CommandList>
			</Command>
		</div>
	),
	Dialog: (
		<Dialog>
			<DialogTrigger render={<Button size="sm" />}>
				<BookOpenIcon aria-hidden />
				Read guidance
			</DialogTrigger>
			<DialogContent showCloseButton={false}>
				<DialogHeader>
					<DialogTitle>Explain the change</DialogTitle>
					<DialogDescription>
						Start with the problem you saw. Describe how your change solves it and how you checked
						the result.
					</DialogDescription>
				</DialogHeader>
				<DialogFooter showCloseButton />
			</DialogContent>
		</Dialog>
	),
	Drawer: <PracticeDrawerExample />,
	"Dropdown Menu": (
		<DropdownMenu>
			<DropdownMenuTrigger render={<Button size="sm" variant="outline" />}>
				Show columns
				<EllipsisIcon aria-hidden />
			</DropdownMenuTrigger>
			<DropdownMenuContent>
				<DropdownMenuCheckboxItem value="author" defaultChecked>
					Author
				</DropdownMenuCheckboxItem>
				<DropdownMenuCheckboxItem value="updated">Last update</DropdownMenuCheckboxItem>
			</DropdownMenuContent>
		</DropdownMenu>
	),
	"Hover Card": (
		<HoverCard>
			<HoverCardTrigger
				render={
					<a
						href="./?path=/docs/ui-hover-card--docs"
						target="_top"
						className="text-sm underline underline-offset-4"
					/>
				}
			>
				Preview a link
			</HoverCardTrigger>
			<HoverCardContent>See how Hover Card opens on focus and closes with Escape.</HoverCardContent>
		</HoverCard>
	),
	Pagination: (
		<Pagination pageCount={3} defaultPage={2} aria-label="Review pages">
			<PaginationList>
				<PaginationItem>
					<PaginationPrevious />
				</PaginationItem>
				{[1, 2, 3].map((page) => (
					<PaginationItem key={page}>
						<PaginationLink page={page} />
					</PaginationItem>
				))}
				<PaginationItem>
					<PaginationNext />
				</PaginationItem>
			</PaginationList>
		</Pagination>
	),
	Popover: (
		<Popover>
			<PopoverTrigger render={<Button size="sm" variant="outline" />}>
				<LockKeyholeIcon aria-hidden />
				Who has access?
			</PopoverTrigger>
			<PopoverContent>
				<PopoverHeader>
					<PopoverTitle>Private draft</PopoverTitle>
					<PopoverDescription>
						Only you can see your changes until you share the draft.
					</PopoverDescription>
				</PopoverHeader>
				<PopoverClose render={<Button size="sm" variant="outline" />}>Got it</PopoverClose>
			</PopoverContent>
		</Popover>
	),
	"Scroll Area": (
		<ScrollArea type="always" viewportClassName="max-h-24" className="w-full max-w-56">
			<ul className="divide-y pe-4 text-sm">
				{[
					"Read the change",
					"Check the tests",
					"Trace the failure",
					"Update the example",
					"Share the draft",
				].map((step) => (
					<li className="py-1.5" key={step}>
						{step}
					</li>
				))}
			</ul>
		</ScrollArea>
	),
	Sheet: (
		<Sheet>
			<SheetTrigger render={<Button size="sm" variant="outline" />}>
				<PanelRightIcon aria-hidden />
				View changes
			</SheetTrigger>
			<SheetContent>
				<SheetHeader>
					<SheetTitle>Invitation links</SheetTitle>
					<SheetDescription>Workspace settings changed</SheetDescription>
				</SheetHeader>
				<SheetBody aria-label="Expiration changes">
					<DescriptionList>
						<DescriptionListRow label="Previous expiry">30 days</DescriptionListRow>
						<DescriptionListRow label="New expiry">7 days</DescriptionListRow>
					</DescriptionList>
					<p className="mt-4 leading-relaxed">Existing links keep their original expiry dates.</p>
				</SheetBody>
				<SheetFooter>
					<SheetClose render={<Button />}>Done</SheetClose>
				</SheetFooter>
			</SheetContent>
		</Sheet>
	),
	Sidebar: <InboxNavigation />,
	Tabs: (
		<Tabs defaultValue="overview" className="items-center">
			<TabsList aria-label="Review views" variant="line">
				<TabsTrigger value="overview">Summary</TabsTrigger>
				<TabsTrigger value="files">Files</TabsTrigger>
			</TabsList>
			<TabsContent value="overview">Two changes requested.</TabsContent>
			<TabsContent value="files">Three files changed.</TabsContent>
		</Tabs>
	),
	"Toast Host": (
		<Button
			size="sm"
			variant="outline"
			onClick={() => {
				toast.success("Draft archived", {
					action: { label: "Undo", onAction: () => toast.info("Draft restored") },
				});
			}}
		>
			<BellIcon aria-hidden />
			Archive draft
		</Button>
	),
	Tooltip: (
		<Tooltip toggleable>
			<TooltipTrigger render={<Button size="sm" variant="ghost" />}>
				<InfoIcon aria-hidden />
				Private notes
			</TooltipTrigger>
			<TooltipContent>Only you can read these notes.</TooltipContent>
		</Tooltip>
	),
};
