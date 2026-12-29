import { cn } from "cn";
import { Check, CircleHelp, LogOut, Menu, MessageSquarePlus, UserRound } from "lucide-react";
import { type ReactNode, useState, useLayoutEffect } from "react";
import { SettingsIcon } from "@/components/icons/concept-icons";
import { AppShell } from "@/components/patterns/navigation/shell/AppShell";
import { PhoneNavigationButton } from "@/components/patterns/navigation/shell/PhoneNavigationButton";
import { SidebarBrand } from "@/components/patterns/navigation/sidebar/SidebarBrand";
import { WorkspaceSwitcher } from "@/components/patterns/navigation/sidebar/WorkspaceSwitcher";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
	Sheet,
	SheetContent,
	SheetHeader,
	SheetTitle,
	SheetBody,
	SheetTrigger,
} from "@/components/ui/sheet";
import {
	Sidebar,
	SidebarHeader,
	SidebarFooter,
	SidebarContent,
	SidebarRail,
	SidebarGroup,
	SidebarGroupLabel,
	SidebarMenu,
	SidebarMenuItem,
	SidebarMenuButton,
	useSidebar,
} from "@/components/ui/sidebar";
import { useIsMobile } from "@/hooks/use-mobile";
import { administration, members, spaces, useJourney, type Page, type Scenario } from "./journey";

const account = [
	["Profile", UserRound],
	["Account settings", SettingsIcon],
	["Send feedback", MessageSquarePlus],
	["Help", CircleHelp],
	["Sign out", LogOut],
] as const;
function Account({ leave }: { leave: () => void }) {
	const { go, native } = useJourney();
	const portrait = <PersonAvatar person={{ name: "Ana Reed" }} size="sm" />;
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					native ? (
						<Button variant="ghost" size="icon" aria-label="AR · Ana Reed account" />
					) : (
						<SidebarMenuButton size="lg" tooltip="Ana Reed" />
					)
				}
			>
				{portrait}
				{!native && (
					<span className="font-medium group-data-[collapsible=icon]:sr-only">Ana Reed</span>
				)}
			</DropdownMenuTrigger>
			<DropdownMenuContent
				side={native ? "bottom" : "top"}
				align={native ? "end" : "start"}
				className="w-56"
			>
				{account.slice(0, native ? 2 : 4).map(([label, Icon]) => (
					<DropdownMenuItem
						key={label}
						onSelect={() => {
							leave();
							go(label);
						}}
					>
						<Icon aria-hidden />
						{label}
					</DropdownMenuItem>
				))}
				{!native && (
					<>
						<DropdownMenuSeparator />
						<DropdownMenuItem
							onSelect={() => {
								leave();
								go("Sign out");
							}}
						>
							<LogOut aria-hidden />
							Sign out
						</DropdownMenuItem>
					</>
				)}
			</DropdownMenuContent>
		</DropdownMenu>
	);
}

const parents: Partial<Record<Page, Page>> = {
	Activity: "Overview",
	Versions: "Workflows",
	"Used by": "Workflows",
	Waiting: "Runs",
	History: "Runs",
	"Delivery actions": "Runs",
	"Review run": "Runs",
	"Saved results": "Runs",
	"Mentor turn": "Runs",
	Delivery: "Runs",
	"Private turn": "Runs",
	"Test run": "Runs",
	"Active test": "Runs",
	"Active turn": "Runs",
	Held: "Runs",
	Cancelled: "Runs",
	"Failure details": "Runs",
	"Production runs": "Runs",
	"Production review": "Runs",
	Source: "Runs",
	"Practice setup": "Practices",
	Activate: "Practices",
	"Workflow version": "Workflows",
	Guide: "Practices",
	Reviews: "Work",
	"Review result": "Work",
	"Filtered work": "Work",
	"Ask Hephaestus": "Mentoring",
	Introduction: "Mentoring",
	"Workspace setup": "Mentoring",
	"Sam Vale": "People",
	"Manage access": "People",
	GitHub: "People",
	GitLab: "People",
	Records: "Overview",
};
export function destinations(admin: boolean, integrated: boolean) {
	return [
		...members,
		...(admin ? administration.filter(([label]) => !integrated || label !== "Calibration") : []),
	];
}

interface FrameProps {
	page: Page;
	scenario: Scenario;
	switchTo: (name: string) => void;
	children: ReactNode;
}
function Navigation({ page, scenario, switchTo }: Omit<FrameProps, "children">) {
	const { admin, go, workspace, integrated, runName } = useJourney();
	const { setOpenMobile, isMobile } = useSidebar();
	useLayoutEffect(() => {
		if (scenario.phone === true && isMobile) {
			setOpenMobile(true);
		}
	}, [scenario.phone, isMobile, setOpenMobile]);
	const workspaces =
		scenario.workspaces === "several"
			? spaces
			: spaces.filter((space) => space.displayName === workspace);
	const close = () => setOpenMobile(false);
	const open = (target: Page) => {
		close();
		go(target);
	};
	const tests = integrated ? "Workflows" : "Calibration";
	const current = [
		"Calibration",
		"Attempt",
		"Comparison",
		"Test plan",
		"Save as test case",
		"Saved cases",
	].includes(page)
		? tests
		: (parents[page] ?? page);
	const group = (label: string, entries: ReturnType<typeof destinations>, show = false) => (
		<SidebarGroup>
			{show && <SidebarGroupLabel>{label}</SidebarGroupLabel>}
			<SidebarMenu aria-label={label}>
				{entries.map(([name, Icon]) => (
					<SidebarMenuItem key={name}>
						<SidebarMenuButton
							isActive={current === name}
							tooltip={name === "Runs" ? runName : name}
							render={
								<a
									href={`#${name}`}
									onClick={(event) => {
										event.preventDefault();
										open(name);
									}}
								/>
							}
						>
							<Icon aria-hidden />
							<span>{name === "Runs" ? runName : name}</span>
						</SidebarMenuButton>
					</SidebarMenuItem>
				))}
			</SidebarMenu>
		</SidebarGroup>
	);
	return (
		<Sidebar collapsible="icon">
			<SidebarHeader>
				<div
					onClickCapture={(event) => {
						if (event.target instanceof Element && event.target.closest("a")) {
							event.preventDefault();
							event.stopPropagation();
							open(workspace ? "Mentoring" : "No workspace");
						}
					}}
				>
					<SidebarBrand home={{ to: "/" }} search={{ onOpen: () => open("Search") }} />
				</div>
				<WorkspaceSwitcher
					workspaces={workspaces}
					activeWorkspace={workspaces.find((space) => space.displayName === workspace)}
					onWorkspaceChange={(space) => {
						close();
						switchTo(space.displayName);
					}}
				/>
			</SidebarHeader>
			<SidebarContent>
				{workspace && (
					<>
						{group("Workspace", [...members])}
						{admin &&
							group(
								"Workspace administration",
								destinations(true, integrated).slice(members.length),
								true,
							)}
					</>
				)}
			</SidebarContent>
			<SidebarFooter>
				<SidebarMenu>
					<SidebarMenuItem>
						<Account leave={close} />
					</SidebarMenuItem>
				</SidebarMenu>
			</SidebarFooter>
			<SidebarRail />
		</Sidebar>
	);
}
export function Frame({ page, scenario, switchTo, children }: FrameProps) {
	const { workspace, native, go } = useJourney();
	const mobile = useIsMobile();
	const [open, setOpen] = useState(true);
	const [drawer, setDrawer] = useState(false);
	if (!native) {
		return (
			<AppShell
				sidebarOpen={open}
				onSidebarOpenChange={setOpen}
				sidebar={<Navigation page={page} scenario={scenario} switchTo={switchTo} />}
				header={mobile ? <PhoneNavigationButton /> : null}
			>
				<StandardPageSurface>{children}</StandardPageSurface>
			</AppShell>
		);
	}
	return (
		<div className="mx-auto flex min-h-svh max-w-[390px] flex-col border-x">
			<header className="flex items-center justify-between border-b px-3 py-2">
				<Sheet open={drawer} onOpenChange={setDrawer}>
					<SheetTrigger
						render={<Button variant="ghost" size="icon" aria-label="Switch workspace" />}
					>
						<Menu aria-hidden />
					</SheetTrigger>
					<SheetContent side="left">
						<SheetHeader>
							<SheetTitle>Switch workspace</SheetTitle>
						</SheetHeader>
						<SheetBody aria-label="Workspaces">
							{spaces.map(({ displayName }) => (
								<Button
									className="w-full justify-start"
									variant="ghost"
									key={displayName}
									onClick={() => {
										setDrawer(false);
										switchTo(displayName);
									}}
								>
									{displayName}
									{workspace === displayName && <Check aria-hidden />}
								</Button>
							))}
						</SheetBody>
					</SheetContent>
				</Sheet>
				<strong className="text-sm">{workspace}</strong>
				<Account leave={() => setDrawer(false)} />
			</header>
			<main className="flex-1 px-4 py-5">{children}</main>
			<nav aria-label="Workspace" className="sticky bottom-0 flex border-t bg-background py-2">
				{members.slice(0, 3).map(([name, Icon]) => (
					<a
						href={`#${name}`}
						onClick={(event) => {
							event.preventDefault();
							go(name);
						}}
						key={name}
						className={cn(
							"flex flex-1 flex-col items-center gap-1 py-1 text-xs font-medium",
							(parents[page] ?? page) === name ? "text-highlight" : "text-muted-foreground",
						)}
					>
						<Icon aria-hidden className="size-5" />
						{name}
					</a>
				))}
			</nav>
		</div>
	);
}
