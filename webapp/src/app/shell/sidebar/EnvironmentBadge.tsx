import { Link } from "@tanstack/react-router";
import { ClockIcon, CopyIcon, GitBranchIcon, GitCommitHorizontalIcon, TagIcon } from "lucide-react";
import type { ComponentProps, ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Badge } from "@/components/ui/badge";
import { FOCUS_RING } from "@/components/ui/focus";
import { OutboundMark } from "@/components/ui/inline-link";
import { Item, ItemActions, ItemContent, ItemMedia, ItemTitle } from "@/components/ui/item";
import { Popover, PopoverContent, PopoverTitle, PopoverTrigger } from "@/components/ui/popover";
import {
	branchPullRequestUrl,
	commitUrl,
	isRelease,
	releaseNotesUrl,
} from "@/domain/items/source-links";
import { copyToClipboard } from "@/lib/clipboard";
import { buildText, type RunningBuild } from "@/lib/running-build";
import { hasText } from "@/lib/text";

export interface EnvironmentBadgeProps {
	/** The name of a deployment that is not production, such as "Staging". */
	name: string;
	build: RunningBuild;
	/** An instance admin also gets the way to the releases that ran here. */
	isAppAdmin?: boolean;
}

/** Tells a server apart from production. Hover or a press shows what runs there and leads to its source. */
export function EnvironmentBadge({ name, build, isAppAdmin = false }: EnvironmentBadgeProps) {
	const { version, branch, commit, startedAt } = build;
	const local = hasText(branch);
	return (
		<Popover openOnHover delay={150} closeDelay={200}>
			<PopoverTrigger
				aria-label={`${name}, what runs here`}
				render={
					<button
						type="button"
						className={cn("flex h-8 min-w-0 items-center rounded-md max-md:h-11", FOCUS_RING)}
					/>
				}
			>
				<Badge variant="warning" className="min-w-0 shrink">
					<span className="truncate">{name}</span>
				</Badge>
			</PopoverTrigger>
			<PopoverContent align="start" className="w-80 gap-0 p-1.5">
				<PopoverTitle className="sr-only">What runs on {name}</PopoverTitle>
				<ul>
					{isRelease(version) && (
						<Fact
							icon={<TagIcon />}
							leadsTo="Release notes"
							link={<NewTab href={releaseNotesUrl(version)} />}
						>
							{version}
						</Fact>
					)}
					{local && (
						<Fact
							icon={<GitBranchIcon />}
							leadsTo="Pull request"
							link={<NewTab href={branchPullRequestUrl(branch)} />}
						>
							{branch}
						</Fact>
					)}
					{hasText(commit) && (
						<Fact
							icon={<GitCommitHorizontalIcon />}
							// A developer's commit may not be on GitHub yet.
							{...(!local && {
								leadsTo: "Changes",
								link: <NewTab href={commitUrl(commit)} />,
							})}
						>
							<span className="font-mono">{commit.slice(0, 7)}</span>
						</Fact>
					)}
					{startedAt !== undefined && (
						<Fact
							icon={<ClockIcon />}
							{...(isAppAdmin && { leadsTo: "Releases", link: <Link to="/admin" /> })}
						>
							Started <RelativeTime value={startedAt} tooltip={!isAppAdmin} />
						</Fact>
					)}
					<Fact
						icon={<CopyIcon />}
						link={
							<button
								type="button"
								onClick={() => copyToClipboard(buildText(name, build), "Version details copied")}
							/>
						}
					>
						Copy details
					</Fact>
				</ul>
			</PopoverContent>
		</Popover>
	);
}

/** One fact with its icon. With a link, the whole row is the target, and `leadsTo` says where it goes. */
function Fact({
	icon,
	link,
	leadsTo,
	children,
}: {
	icon: ReactNode;
	link?: ReactElement;
	leadsTo?: string;
	children: ReactNode;
}) {
	return (
		<li>
			<Item size="xs" variant={link === undefined ? "default" : "interactive"} render={link}>
				<ItemMedia variant="icon">{icon}</ItemMedia>
				<ItemContent>
					<ItemTitle className="font-normal">
						<span>{children}</span>
					</ItemTitle>
				</ItemContent>
				{leadsTo !== undefined && (
					<ItemActions>
						<span className="text-xs text-muted-foreground">
							{leadsTo}
							{link?.type === NewTab && <OutboundMark />}
						</span>
					</ItemActions>
				)}
			</Item>
		</li>
	);
}

function NewTab(props: ComponentProps<"a">) {
	// oxlint-disable-next-line hephaestus/new-tab-link-says-so -- The row has the mark after its last word.
	return <a target="_blank" rel="noopener noreferrer" {...props} />;
}
