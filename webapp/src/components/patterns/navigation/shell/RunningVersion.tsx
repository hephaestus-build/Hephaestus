import { Link } from "@tanstack/react-router";
import { CopyIcon } from "lucide-react";
import type { ReactNode } from "react";

import { DropdownMenuGroup, DropdownMenuItem } from "@/components/ui/dropdown-menu";
import { OutboundMark } from "@/components/ui/inline-link";
import { copyToClipboard } from "@/lib/clipboard";
import { buildText, type RunningBuild } from "@/lib/running-build";
import { commitUrl, isRelease, releaseNotesUrl } from "@/lib/source-links";
import { hasText } from "@/lib/text";

export interface RunningVersionProps {
	/** The name of a deployment that is not production, such as "Staging". */
	environmentName?: string;
	build: RunningBuild;
}

/**
 * Which version runs here, as the last line of the account menu. A deployment that is not production
 * has its name in front, and what a bug report needs behind it.
 */
export function RunningVersion({ environmentName, build }: RunningVersionProps) {
	const { version, commit } = build;
	const release = isRelease(version);
	const prefix = environmentName === undefined ? "Hephaestus" : `${environmentName} ·`;
	// A build between two releases has no number, so its commit stands in for one.
	let versionItem = (
		<DropdownMenuItem variant="quiet" className="min-w-0" render={<Link to="/about" />}>
			<span className="truncate">{prefix} Development</span>
		</DropdownMenuItem>
	);
	if (release) {
		versionItem = (
			<OutboundItem href={releaseNotesUrl(version)}>
				<span className="truncate">
					{prefix} {version}
				</span>
				<span className="sr-only">release notes</span>
			</OutboundItem>
		);
	} else if (hasText(commit)) {
		versionItem = (
			<OutboundItem href={commitUrl(commit)}>
				<span className="truncate">
					{prefix} {commit.slice(0, 7)}
				</span>
			</OutboundItem>
		);
	}

	return (
		<DropdownMenuGroup aria-label="Version" className="ms-0.5 flex items-center">
			{versionItem}
			{environmentName !== undefined && (
				<>
					{hasText(commit) && release && (
						<OutboundItem href={commitUrl(commit)} className="shrink-0">
							<span className="sr-only">Commit </span>
							<span className="whitespace-nowrap">{commit.slice(0, 7)}</span>
						</OutboundItem>
					)}
					<DropdownMenuItem
						variant="quiet"
						className="ms-auto shrink-0"
						aria-label="Copy version details"
						onSelect={() =>
							copyToClipboard(buildText(environmentName, build), "Version details copied")
						}
					>
						<CopyIcon aria-hidden className="size-3.5" />
					</DropdownMenuItem>
				</>
			)}
		</DropdownMenuGroup>
	);
}

function OutboundItem({
	href,
	className = "min-w-0",
	children,
}: {
	href: string;
	className?: string;
	children: ReactNode;
}) {
	return (
		<DropdownMenuItem
			variant="quiet"
			className={className}
			render={<a href={href} target="_blank" rel="noopener noreferrer" />}
		>
			{children}
			<OutboundMark />
		</DropdownMenuItem>
	);
}
