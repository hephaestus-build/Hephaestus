import { GlobeIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";

import type { Contributor } from "@/api/types.gen";
import { ContributorGrid } from "@/components/patterns/content/ContributorGrid";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { FOCUS_RING } from "@/components/ui/focus";
import { OutboundMark } from "@/components/ui/inline-link";
import { projectHost } from "@/domain/integrations/tool-navigation";
import { AccountRef } from "@/domain/items/AccountRef";
import { avatarOfSize } from "@/domain/people/picture-size";

import { Mark as GitHubMark } from "@/integrations/github/components/Mark";
import { getInitials } from "@/lib/initials";
import type { LoadState } from "@/lib/panel-state";

import type { TeamMember } from "./team";

export interface AboutPeopleProps {
	team: readonly TeamMember[];
	/** Keep previously loaded people visible during a failed refresh. */
	contributors: Contributor[];
	contributorsState: LoadState;
}

/** The people who lead the project. Their two columns stand on the columns of the contributors below. */
export function Leads({ members }: { members: readonly TeamMember[] }) {
	return (
		<ul className="grid gap-x-4 gap-y-6 @2xl/surface:grid-cols-2">
			{members.map((member) => (
				<Lead key={member.id} member={member} />
			))}
		</ul>
	);
}

/** Everybody else who contributed. */
export function Contributors({
	contributors,
	contributorsState,
}: Pick<AboutPeopleProps, "contributors" | "contributorsState">) {
	if (contributorsState.status === "ready" && contributors.length === 0) {
		return null;
	}
	return (
		<Section size="label" level={3} title="Contributors">
			<ContributorGrid
				layout="page"
				renderLogin={(login) => <AccountRef provider={projectHost.provider} name={`@${login}`} />}
				pictureOfSize={avatarOfSize}
				contributors={contributors}
				loading={contributorsState.status === "loading"}
			/>
			{contributorsState.status === "error" && (
				<QueryErrorAlert title="We could not load the contributor list" {...contributorsState} />
			)}
		</Section>
	);
}

function Lead({ member }: { member: TeamMember }) {
	const { name, role, avatarUrl, login, crop, htmlUrl, websiteUrl } = member;
	return (
		<li className="flex items-center gap-4">
			<Avatar aria-hidden className="size-20 overflow-hidden">
				<AvatarImage src={avatarUrl} alt="" className={crop} />
				<AvatarFallback>{getInitials(name, login)}</AvatarFallback>
			</Avatar>
			<div className="min-w-0">
				<h3 className="font-semibold">{name}</h3>
				<p className="text-sm text-muted-foreground">{role}</p>
				<p className="mt-1.5 flex flex-wrap gap-x-4 gap-y-1 text-sm">
					<ProfileLink href={htmlUrl} icon={<GitHubMark aria-hidden size={14} />}>
						@{login}
					</ProfileLink>
					<ProfileLink href={websiteUrl} icon={<GlobeIcon className="size-3.5" />}>
						Website<span className="sr-only"> of {name}</span>
					</ProfileLink>
				</p>
			</div>
		</li>
	);
}

function ProfileLink({
	href,
	icon,
	children,
}: {
	href: string;
	icon: ReactNode;
	children: ReactNode;
}) {
	return (
		<a
			href={href}
			target="_blank"
			rel="noopener noreferrer"
			className={cn(
				"inline-flex items-center gap-1.5 rounded-sm text-muted-foreground hover:text-highlight",
				FOCUS_RING,
			)}
		>
			{icon}
			<span>
				{children}
				<OutboundMark wordsOnly />
			</span>
		</a>
	);
}
