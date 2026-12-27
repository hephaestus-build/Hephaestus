import { TagIcon } from "@primer/octicons-react";
import { Link } from "@tanstack/react-router";
import { History, ListChecks, LogOut, Target, UserRoundCog } from "lucide-react";

import { cn } from "cn";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { INLINE_LINK_CLASS, OutboundMark } from "@/components/common/outbound-link";
import { ModeToggle } from "@/components/layout/ModeToggle";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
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
	/** The Ask Hephaestus button and its panel, where Hephaestus can answer the reader on this page. */
	conversation?: React.ReactNode;
	/** Whether the account menu links to the reader's Get started page in this workspace. */
	showGetStarted?: boolean;
	onLogin: () => void;
	onLogout: () => void;
	/** Reads the session again when the server could not answer. */
	onRetrySession: () => void;
}

/**
 * The place of a header button that loads after the page, such as Ask Hephaestus: kept while it
 * loads, so the controls beside it do not move when it arrives. It takes its size from the button.
 */
export function HeaderButtonSlot() {
	return <span aria-hidden className={cn(buttonVariants({ size: "icon" }), "invisible")} />;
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
	conversation,
	showGetStarted = false,
	avatarUrl,
	onLogin,
	onLogout,
	onRetrySession,
}: HeaderProps) {
	const initials = getInitials(name, username);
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
					<a
						href="https://github.com/hephaestus-build/Hephaestus"
						target="_blank"
						rel="noopener noreferrer"
						className={cn(
							INLINE_LINK_CLASS,
							"hidden py-1 text-sm font-medium underline decoration-border sm:inline-block",
						)}
					>
						Code on GitHub
						<OutboundMark />
					</a>
				)}
				{isAuthenticated ? commandPalette : null}
				{isAuthenticated ? feedbackDialog : null}
				{isAuthenticated ? conversation : null}
				<ModeToggle />
				<div className="flex items-center gap-1 sm:gap-2">
					{isAuthenticated && (
						<div className="flex items-center gap-1 sm:gap-2">
							<DropdownMenu>
								<DropdownMenuTrigger
									// The initials show when there is no picture, so the name holds them too (WCAG 2.5.3).
									aria-label={`Account, ${initials}`}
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
								<DropdownMenuContent className="w-56" align="end">
									<DropdownMenuGroup>
										<DropdownMenuLabel className="font-normal">
											<div className="flex flex-col space-y-1">
												<p className="text-sm leading-none font-medium">{name}</p>
											</div>
										</DropdownMenuLabel>
									</DropdownMenuGroup>
									<DropdownMenuSeparator />
									<DropdownMenuGroup>
										{showGetStarted && workspaceSlug !== undefined && (
											<DropdownMenuItem
												render={
													<Link
														to="/w/$workspaceSlug/onboarding"
														params={{ workspaceSlug }}
														hash="get-started"
														className="[&]:no-underline"
													/>
												}
											>
												<ListChecks aria-hidden />
												<span>Get started</span>
											</DropdownMenuItem>
										)}
										<DropdownMenuItem
											render={
												<Link
													to="/our-work"
													search={{ chromeWorkspace: workspaceSlug }}
													className="[&]:no-underline"
												/>
											}
										>
											<Target aria-hidden />
											<span>Our work</span>
										</DropdownMenuItem>
										<DropdownMenuItem
											render={
												<Link
													to="/settings"
													search={{ chromeWorkspace: workspaceSlug }}
													className="[&]:no-underline"
												/>
											}
										>
											<UserRoundCog />
											<span>User settings</span>
										</DropdownMenuItem>
										<DropdownMenuItem
											render={
												<Link to="/product-feedback" search={{ chromeWorkspace: workspaceSlug }} />
											}
										>
											<History aria-hidden />
											<span>Your reports</span>
										</DropdownMenuItem>
									</DropdownMenuGroup>
									<DropdownMenuSeparator />
									<DropdownMenuItem onSelect={onLogout}>
										<LogOut />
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
