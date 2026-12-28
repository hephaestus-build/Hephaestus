import { TagIcon } from "@primer/octicons-react";
import { Link } from "@tanstack/react-router";
import { ListChecks, LogOut, ShieldCheck, SunMoon } from "lucide-react";
import { useRef } from "react";
import { accountPages } from "@/lib/commands/member-pages";
import { reportsWaiting } from "@/lib/commands/reports-waiting";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { useTheme } from "@/runtime/theme/ThemeContext";
import { pageIcons } from "./page-icons";

import { cn } from "cn";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { ModeToggle } from "@/components/patterns/navigation/ModeToggle";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuRadioGroup,
	DropdownMenuRadioItem,
	DropdownMenuSeparator,
	DropdownMenuSub,
	DropdownMenuSubContent,
	DropdownMenuSubTrigger,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { getInitials } from "@/lib/avatar";
import { firstNonBlank, hasText } from "@/lib/text";
import type { Session } from "@/runtime/auth/AuthContext";
import { type EnvironmentTone, resolveHeaderBadge } from "./version";

const ENV_DOT: Record<EnvironmentTone, string> = {
	staging: "bg-warning",
	local: "bg-muted-foreground/50",
};

export interface HeaderProps {
	publicLanding?: boolean;
	sidebarTrigger?: React.ReactNode;
	version: string;
	environmentName: string;
	isProduction: boolean;
	/** An unchecked session can open the workspace through the login route. */
	session: Session;
	sessionRetryPending: boolean;
	name?: string;
	username?: string;
	avatarUrl?: string;
	workspaceSlug?: string;
	/** The search button that opens the command palette, and the palette. */
	commandPalette?: React.ReactNode;
	feedbackDialog?: React.ReactNode;
	/** Whether the account menu links to the reader's Get started page in this workspace. */
	showGetStarted?: boolean;
	/** An instance admin reaches instance administration from the account menu. */
	isAppAdmin?: boolean;
	/** Product feedback that waits for an instance admin. */
	waitingReports?: number;
	onLogin: () => void;
	onLogout: () => void;
	/** Reads the session again when the server could not answer. */
	onRetrySession: () => void;
}

export default function Header({
	publicLanding = false,
	sidebarTrigger,
	version,
	environmentName,
	isProduction,
	session,
	sessionRetryPending,
	name,
	username,
	workspaceSlug,
	commandPalette,
	feedbackDialog,
	showGetStarted = false,
	isAppAdmin = false,
	waitingReports = 0,
	avatarUrl,
	onLogin,
	onLogout,
	onRetrySession,
}: HeaderProps) {
	const initials = getInitials(name, username);
	const waitingFeedback =
		isAppAdmin && waitingReports > 0 ? reportsWaiting(waitingReports) : undefined;
	const waitingNumber = waitingReports > 99 ? "99+" : waitingReports;
	const openingGetStarted = useRef(false);
	const hasWorkspace = Boolean(workspaceSlug);
	const badge = resolveHeaderBadge(version, environmentName, isProduction);
	// Below 400px the mark alone stands for the home link, so the controls on the right keep their room.
	const logo = (
		<span className="inline-flex">
			<HephaestusLogo
				className={publicLanding ? "gap-2.5" : "gap-1 sm:gap-2"}
				markClassName={publicLanding ? "size-10" : "size-8"}
				wordmarkClassName={
					publicLanding ? "text-xl" : "text-base max-[400px]:sr-only @2xl/header:text-xl"
				}
			/>
		</span>
	);

	const isAuthenticated = session === "signed-in";

	return (
		<header
			className={cn(
				"@container/header flex shrink-0 items-center justify-between gap-2",
				publicLanding
					? "mx-auto h-18 w-full max-w-6xl px-4 md:px-6"
					: "h-16 transition-[width,height] ease-linear group-has-data-[collapsible=icon]/sidebar-wrapper:h-12",
			)}
		>
			<div className={cn("flex items-center gap-1 sm:gap-2", !publicLanding && "px-2 sm:px-4")}>
				{sidebarTrigger}
				<div className="flex items-center gap-2">
					{hasWorkspace ? (
						<Link
							to="/w/$workspaceSlug"
							params={{ workspaceSlug: workspaceSlug ?? "" }}
							aria-label="Hephaestus home"
							className="group/logo flex items-center gap-2 rounded-md focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:outline-hidden"
						>
							{logo}
						</Link>
					) : (
						<Link
							to="/"
							preload={session === "unchecked" ? false : undefined}
							aria-label="Hephaestus home"
							className="group/logo flex items-center gap-2 rounded-md focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:outline-hidden"
						>
							{logo}
						</Link>
					)}
					{!publicLanding &&
						(badge.kind === "release" ? (
							<Tooltip>
								<TooltipTrigger
									render={
										<a
											href={badge.href}
											target="_blank"
											rel="noopener noreferrer"
											aria-label={badge.ariaLabel}
											className="mt-1 hidden items-center gap-1 font-mono text-xs text-muted-foreground transition-colors hover:text-foreground @4xl/header:flex"
										/>
									}
								>
									<TagIcon size={12} />
									<span>{badge.label}</span>
									<OutboundMark />
								</TooltipTrigger>
								<TooltipContent>{badge.tooltip}</TooltipContent>
							</Tooltip>
						) : (
							<Tooltip>
								<TooltipTrigger
									render={
										// A button, so a keyboard reader can open the tooltip and read a name cut short, and
										// the label names it.
										<Badge
											variant="muted"
											render={<button type="button" />}
											className="hidden max-w-48 @4xl/header:inline-flex"
										/>
									}
								>
									<span
										aria-hidden
										className={cn("size-1.5 shrink-0 rounded-full", ENV_DOT[badge.tone])}
									/>
									{/* A long name is cut short here; the tooltip and the accessible name keep all of it. */}
									<span className="min-w-0 truncate">{badge.label}</span>
								</TooltipTrigger>
								<TooltipContent>{badge.tooltip}</TooltipContent>
							</Tooltip>
						))}
				</div>
			</div>
			<div className={cn("flex items-center gap-1 sm:gap-2", !publicLanding && "px-2 sm:px-4")}>
				{publicLanding && (
					<InlineLink
						href="https://github.com/hephaestus-build/Hephaestus"
						external
						tone="prose"
						size="sm"
						className="hidden min-h-7 content-center sm:inline-block"
					>
						Code on GitHub
					</InlineLink>
				)}
				{isAuthenticated ? commandPalette : null}
				{isAuthenticated ? feedbackDialog : null}
				{!isAuthenticated && <ModeToggle />}
				<div className="flex items-center gap-1 sm:gap-2">
					{isAuthenticated && (
						<div className="flex items-center gap-1 sm:gap-2">
							<DropdownMenu
								onOpenChange={(open) => {
									if (open) {
										openingGetStarted.current = false;
									}
								}}
							>
								<div className="relative">
									<DropdownMenuTrigger
										// The initials show when there is no picture, so the name holds them too (WCAG 2.5.3).
										aria-label={`Account, ${initials}${waitingFeedback === undefined ? "" : `, ${waitingFeedback}`}`}
										render={<Button variant="ghost" size="icon" shape="pill" />}
									>
										<Avatar className="hover:brightness-90">
											<AvatarImage
												src={firstNonBlank(avatarUrl)}
												alt={hasText(username) ? `${username}’s avatar` : ""}
											/>
											<AvatarFallback>{initials}</AvatarFallback>
										</Avatar>
									</DropdownMenuTrigger>
									{waitingFeedback !== undefined && (
										<Badge
											variant="destructive"
											size="xs"
											className="pointer-events-none absolute -end-1 top-0"
											aria-hidden
										>
											{waitingNumber}
										</Badge>
									)}
								</div>
								<DropdownMenuContent
									className="w-60"
									align="end"
									// The section can arrive after the menu closes. Its heading recovers focus from main.
									finalFocus={() =>
										openingGetStarted.current
											? (document.getElementById("get-started-title") ??
												document.getElementById("main-content"))
											: undefined
									}
								>
									<DropdownMenuGroup>
										<DropdownMenuLabel className="font-normal">
											<span className="text-sm font-medium wrap-anywhere">{name ?? username}</span>
										</DropdownMenuLabel>
									</DropdownMenuGroup>
									<DropdownMenuSeparator />
									<DropdownMenuGroup>
										{showGetStarted && workspaceSlug !== undefined && (
											<DropdownMenuItem
												onSelect={() => {
													openingGetStarted.current = true;
												}}
												render={
													<Link
														to="/w/$workspaceSlug/onboarding"
														params={{ workspaceSlug }}
														hash="get-started"
													/>
												}
											>
												<ListChecks aria-hidden />
												<span>Get started</span>
											</DropdownMenuItem>
										)}
										{accountPages(workspaceSlug).map(({ id, link }) => {
											const Icon = pageIcons[id];
											return (
												<DropdownMenuItem key={id} render={<Link {...link} />}>
													{Icon && <Icon aria-hidden />}
													<span>{PAGE_LABELS[id]}</span>
												</DropdownMenuItem>
											);
										})}
									</DropdownMenuGroup>
									<DropdownMenuSeparator />
									<ThemeMenu />
									{isAppAdmin && (
										<DropdownMenuItem
											render={<Link to="/admin" search={{ chromeWorkspace: workspaceSlug }} />}
										>
											<ShieldCheck aria-hidden />
											<span>{PAGE_LABELS["instance-administration"]}</span>
											{waitingFeedback !== undefined && (
												<Badge variant="secondary" className="ms-auto">
													<span aria-hidden>{waitingNumber}</span>
													<span className="sr-only">, {waitingFeedback}</span>
												</Badge>
											)}
										</DropdownMenuItem>
									)}
									<DropdownMenuSeparator />
									<DropdownMenuItem onSelect={onLogout}>
										<LogOut aria-hidden />
										<span>Sign out</span>
									</DropdownMenuItem>
								</DropdownMenuContent>
							</DropdownMenu>
						</div>
					)}
					{session === "unchecked" && (
						<Button variant="outline" render={<Link to="/login" preload={false} />}>
							Open your workspace
						</Button>
					)}
					{(session === "signed-out" || session === "loading") && (
						<Button variant="outline" onClick={onLogin} disabled={session === "loading"}>
							Sign in
						</Button>
					)}
					{/* Mounted before its text, so that screen readers announce the change. */}
					<p
						aria-live="polite"
						className="text-xs leading-tight text-muted-foreground empty:sr-only max-sm:max-w-16 sm:text-sm"
					>
						{session === "unavailable" ? (
							<>
								{/* A phone has room for the short forms; only the shown one is read out. */}
								<span className="sm:hidden">Not reachable</span>
								<span className="max-sm:hidden">Hephaestus is not reachable right now</span>
							</>
						) : null}
					</p>
					{session === "unavailable" && (
						<Button
							variant="outline"
							size="sm"
							pending={sessionRetryPending}
							onClick={onRetrySession}
						>
							{sessionRetryPending ? "Reconnecting…" : "Reconnect"}
						</Button>
					)}
				</div>
			</div>
		</header>
	);
}

function ThemeMenu() {
	const { theme, setTheme } = useTheme();
	return (
		<DropdownMenuSub>
			<DropdownMenuSubTrigger>
				<SunMoon aria-hidden />
				<span>Theme</span>
			</DropdownMenuSubTrigger>
			<DropdownMenuSubContent>
				<DropdownMenuRadioGroup value={theme} onValueChange={setTheme}>
					<DropdownMenuRadioItem value="light">Light</DropdownMenuRadioItem>
					<DropdownMenuRadioItem value="dark">Dark</DropdownMenuRadioItem>
					<DropdownMenuRadioItem value="system">System</DropdownMenuRadioItem>
				</DropdownMenuRadioGroup>
			</DropdownMenuSubContent>
		</DropdownMenuSub>
	);
}
