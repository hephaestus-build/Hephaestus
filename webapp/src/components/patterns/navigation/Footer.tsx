import { ClockIcon, GitBranchIcon, GitCommitIcon } from "@primer/octicons-react";
import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";
import { OutboundMark } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { hasText } from "@/lib/text";

export interface FooterProps {
	className?: string;
	isProduction?: boolean;
	/** Whether this server publishes Hephaestus in numbers, so the footer links it. */
	showPublicUsage?: boolean;
	buildInfo?: {
		branch?: string;
		commit?: string;
		deployedAt?: string;
	};
}

export default function Footer({
	className,
	isProduction,
	showPublicUsage,
	buildInfo,
}: FooterProps) {
	const showBuildInfo =
		isProduction !== true &&
		(hasText(buildInfo?.branch) || hasText(buildInfo?.commit) || hasText(buildInfo?.deployedAt));

	return (
		<footer className={cn("border-t border-sidebar-border bg-sidebar py-2", className)}>
			<div
				className={cn("flex flex-col items-center justify-between gap-2 xl:flex-row", PAGE_GUTTERS)}
			>
				<p className="text-center text-sm text-muted-foreground xl:text-left">
					Built by{" "}
					<a
						href="https://github.com/ls1intum"
						target="_blank"
						rel="noopener noreferrer"
						className="font-medium underline underline-offset-4 hover:text-foreground"
					>
						AET Team
						<OutboundMark />
					</a>{" "}
					at{" "}
					<a
						href="https://www.tum.de/en/"
						target="_blank"
						rel="noopener noreferrer"
						className="font-medium underline underline-offset-4 hover:text-foreground"
					>
						TUM
						<OutboundMark />
					</a>
					. Source on{" "}
					<a
						href="https://github.com/hephaestus-build/Hephaestus"
						target="_blank"
						rel="noopener noreferrer"
						className="font-medium underline underline-offset-4 hover:text-foreground"
					>
						GitHub
						<OutboundMark />
					</a>
					.
				</p>

				<div className="flex min-w-0 flex-wrap items-center justify-center gap-4">
					<nav className="flex flex-wrap justify-center gap-4 sm:gap-6">
						<Link
							to="/about"
							className="text-sm text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
						>
							About
						</Link>
						{showPublicUsage === true && (
							<Link
								to="/usage"
								className="text-sm text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
							>
								Hephaestus in numbers
							</Link>
						)}
						<a
							href="https://github.com/hephaestus-build/Hephaestus/releases"
							target="_blank"
							rel="noopener noreferrer"
							className="text-sm text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
						>
							Releases
							<OutboundMark />
						</a>
						<Link
							to="/privacy"
							className="text-sm text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
						>
							Privacy
						</Link>
						<Link
							to="/imprint"
							className="text-sm text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
						>
							Imprint
						</Link>
					</nav>

					{showBuildInfo && (
						<div className="hidden items-center gap-2 border-l border-sidebar-border pl-4 font-mono text-xs text-muted-foreground xl:flex">
							{hasText(buildInfo.branch) && (
								<Tooltip>
									<TooltipTrigger
										render={
											<a
												href={`https://github.com/hephaestus-build/Hephaestus/tree/${buildInfo.branch}`}
												target="_blank"
												rel="noopener noreferrer"
												aria-label={`View branch ${buildInfo.branch} (opens in a new tab)`}
												className="flex items-center gap-1 transition-colors hover:text-foreground"
											/>
										}
									>
										<GitBranchIcon size={12} />
										<span className="max-w-20 truncate">{buildInfo.branch}</span>
										<OutboundMark />
									</TooltipTrigger>
									<TooltipContent>{buildInfo.branch}</TooltipContent>
								</Tooltip>
							)}

							{hasText(buildInfo.commit) && (
								<Tooltip>
									<TooltipTrigger
										render={
											<a
												href={`https://github.com/hephaestus-build/Hephaestus/commit/${buildInfo.commit}`}
												target="_blank"
												rel="noopener noreferrer"
												aria-label={`View commit ${buildInfo.commit.slice(0, 7)} (opens in a new tab)`}
												className="flex items-center gap-1 transition-colors hover:text-foreground"
											/>
										}
									>
										<GitCommitIcon size={12} />
										<span>{buildInfo.commit.slice(0, 7)}</span>
										<OutboundMark />
									</TooltipTrigger>
									<TooltipContent>{buildInfo.commit}</TooltipContent>
								</Tooltip>
							)}

							{hasText(buildInfo.deployedAt) && (
								<span className="flex items-center gap-1">
									<ClockIcon size={12} aria-hidden />
									<RelativeTime value={buildInfo.deployedAt} />
								</span>
							)}
						</div>
					)}
				</div>
			</div>
		</footer>
	);
}
