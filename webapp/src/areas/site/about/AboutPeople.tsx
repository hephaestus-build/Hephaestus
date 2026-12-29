import { GlobeIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { Contributor } from "@/api/types.gen";
import { GitHubIcon } from "@/components/icons/brand";
import { ContributorGrid } from "@/components/patterns/content/ContributorGrid";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { OutboundMark } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { getInitials } from "@/lib/avatar";
import type { LoadState } from "@/lib/panel-state";

import type { TeamMember } from "./team";

export interface AboutPeopleProps {
	team: readonly TeamMember[];
	/** Keep previously loaded people visible during a failed refresh. */
	contributors: Contributor[];
	contributorsState: LoadState;
}

/** The people who lead the project. */
export function Team({ members }: { members: readonly TeamMember[] }) {
	return (
		<ul className="grid gap-3 @2xl/surface:grid-cols-2">
			{members.map((member) => (
				<Person key={member.id} member={member} />
			))}
		</ul>
	);
}

/** Everybody who contributed. */
export function Contributors({
	contributors,
	contributorsState,
}: Pick<AboutPeopleProps, "contributors" | "contributorsState">) {
	return (
		<Section size="lg" title="Contributors">
			<ContributorGrid
				layout="page"
				contributors={contributors}
				loading={contributorsState.status === "loading"}
			/>
			{contributorsState.status === "error" && (
				<QueryErrorAlert title="We could not load the contributor list" {...contributorsState} />
			)}
		</Section>
	);
}

function Person({ member }: { member: TeamMember }) {
	const { name, role, avatarUrl, login, crop, htmlUrl, websiteUrl } = member;
	return (
		<li className="flex">
			<Item variant="outline">
				<ItemMedia>
					<Avatar aria-hidden className="size-16 overflow-hidden">
						<AvatarImage src={avatarUrl} alt="" className={crop} />
						<AvatarFallback>{getInitials(name, login)}</AvatarFallback>
					</Avatar>
				</ItemMedia>
				<ItemContent>
					<ItemTitle>
						<h3 className="font-semibold">{name}</h3>
					</ItemTitle>
					<ItemDescription>{role}</ItemDescription>
				</ItemContent>
				<ItemActions>
					<ProfileLink
						href={htmlUrl}
						label="GitHub"
						name={`${name} on GitHub`}
						icon={<GitHubIcon />}
					/>
					<ProfileLink
						href={websiteUrl}
						label="Website"
						name={`Website of ${name}`}
						icon={<GlobeIcon />}
					/>
				</ItemActions>
			</Item>
		</li>
	);
}

function ProfileLink({
	href,
	label,
	name,
	icon,
}: {
	href: string;
	label: string;
	name: string;
	icon: ReactNode;
}) {
	return (
		<Tooltip>
			<TooltipTrigger
				render={
					<Button
						variant="quiet"
						size="icon-sm"
						render={<a href={href} target="_blank" rel="noopener noreferrer" />}
					/>
				}
			>
				{icon}
				<span className="sr-only">{name}</span>
				<OutboundMark wordsOnly />
			</TooltipTrigger>
			<TooltipContent>{label}</TooltipContent>
		</Tooltip>
	);
}
