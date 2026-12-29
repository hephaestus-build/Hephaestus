import type { Contributor } from "@/api/types.gen";
import { ContributorGrid, PEOPLE_GRID } from "@/components/patterns/content/ContributorGrid";
import { MetaRow } from "@/components/patterns/content/MetaRow";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { InlineLink } from "@/components/ui/inline-link";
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

/** The people who lead the project. */
export function Team({ members }: { members: readonly TeamMember[] }) {
	return (
		<ul className={PEOPLE_GRID}>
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
			<p>
				<InlineLink tone="prose" external href={CONTRIBUTORS_URL}>
					View contributors on GitHub
				</InlineLink>
			</p>
		</Section>
	);
}

function Person({ member }: { member: TeamMember }) {
	const { name, role, avatarUrl, login, crop, htmlUrl, websiteUrl } = member;
	return (
		<li className="flex items-center gap-3">
			<Avatar aria-hidden className="size-12 overflow-hidden">
				<AvatarImage src={avatarUrl} alt="" className={crop} />
				<AvatarFallback>{getInitials(name, login)}</AvatarFallback>
			</Avatar>
			<div className="min-w-0 text-sm">
				<h3 className="font-medium">{name}</h3>
				<p className="text-muted-foreground">{role}</p>
				<MetaRow
					captions={[
						<InlineLink key="github" tone="muted" external href={htmlUrl}>
							GitHub<span className="sr-only"> profile of {name}</span>
						</InlineLink>,
						<InlineLink key="website" tone="muted" external href={websiteUrl}>
							Website<span className="sr-only"> of {name}</span>
						</InlineLink>,
					]}
				/>
			</div>
		</li>
	);
}
