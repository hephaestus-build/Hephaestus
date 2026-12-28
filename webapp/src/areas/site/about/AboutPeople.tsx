import { GlobeIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { Contributor } from "@/api/types.gen";
import { GitHubIcon } from "@/components/icons/brand";
import { ContributorGrid } from "@/components/patterns/content/ContributorGrid";
import { Section, sectionTitleVariants } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { getInitials } from "@/lib/avatar";
import type { LoadState } from "@/lib/panel-state";
import { CONTRIBUTORS_URL } from "@/lib/source-links";

import type { TeamMember } from "./team";

export interface AboutPeopleProps {
	team: readonly TeamMember[];
	/** Keep previously loaded people visible during a failed refresh. */
	contributors: Contributor[];
	contributorsState: LoadState;
}

/** The two people who lead the project, then everybody who contributed. */
export function AboutPeople({ team, contributors, contributorsState }: AboutPeopleProps) {
	return (
		<>
			<ul className="space-y-6 py-3">
				{team.map((member) => (
					<Person key={member.id} member={member} />
				))}
			</ul>
			<Section level={3} title="Contributors">
				<ContributorGrid
					layout="page"
					contributors={contributors}
					loading={contributorsState.status === "loading"}
				/>
				{contributorsState.status === "error" && (
					<QueryErrorAlert title="We could not load the contributor list" {...contributorsState} />
				)}
				<p>
					<InlineLink tone="prose" external href={CONTRIBUTORS_URL}>
						View contributors on GitHub
					</InlineLink>
				</p>
			</Section>
		</>
	);
}

function Person({ member }: { member: TeamMember }) {
	const { name, role, avatarUrl, login, crop, htmlUrl, websiteUrl } = member;
	return (
		<li className="flex items-center gap-5">
			<Avatar aria-hidden size="xl" className="overflow-hidden">
				<AvatarImage src={avatarUrl} alt="" className={crop} />
				<AvatarFallback>{getInitials(name, login)}</AvatarFallback>
			</Avatar>
			<div className="min-w-0">
				<h3 className={sectionTitleVariants()}>{name}</h3>
				<p className="text-muted-foreground">{role}</p>
				{/* The first icon, not the edge of its button, stands below the text. */}
				<div className="-ms-2.5 flex gap-2">
					<IconLink label={`${name} on GitHub`} href={htmlUrl}>
						<GitHubIcon aria-hidden />
					</IconLink>
					<IconLink label={`Website of ${name}`} href={websiteUrl}>
						<GlobeIcon aria-hidden />
					</IconLink>
				</div>
			</div>
		</li>
	);
}

function IconLink({ label, href, children }: { label: string; href: string; children: ReactNode }) {
	return (
		<Tooltip type="label">
			<TooltipTrigger
				render={
					<Button
						variant="quiet"
						size="icon"
						render={<a href={href} target="_blank" rel="noopener noreferrer" />}
					/>
				}
			>
				{children}
				<span className="sr-only">{label}</span>
				<OutboundMark wordsOnly />
			</TooltipTrigger>
			<TooltipContent>{label}</TooltipContent>
		</Tooltip>
	);
}
