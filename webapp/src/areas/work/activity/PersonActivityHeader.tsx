import { DetailDrawerHeader } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { getProviderTerms, type ProviderType } from "@/lib/provider/provider-terms";
import { hasText } from "@/lib/text";

import { PersonAvatar } from "@/components/ui/avatar";
import { activityPersonName, type ActivityPersonIdentity } from "./activity-people-rows";

/** The available profile identity, shared by public and member person levels. */
export function PersonActivityHeader({
	nested,
	path,
	login,
	person,
	loading = false,
	providerType,
	scope,
}: {
	nested?: boolean;
	path: LevelPath;
	login: string;
	person?: ActivityPersonIdentity;
	loading?: boolean;
	providerType: ProviderType;
	scope?: string;
}) {
	const name = activityPersonName(person, login);
	const profile =
		providerType === "UNKNOWN"
			? login
			: `${login} on ${getProviderTerms(providerType).displayName}`;
	return (
		<DetailDrawerHeader nested={nested} path={path} current={name}>
			<div className="flex min-w-0 items-start gap-3">
				{person === undefined ? (
					loading && <Skeleton className="size-10 shrink-0 rounded-full" />
				) : (
					<PersonAvatar person={person} size="lg" />
				)}
				<div className="min-w-0 space-y-1">
					<DrawerTitle title={name} size="lg" className="line-clamp-3 min-w-0">
						{loading && person === undefined ? (
							<>
								<span className="sr-only">{login}</span>
								<Skeleton className="h-8 w-40 max-w-full" />
							</>
						) : (
							name
						)}
					</DrawerTitle>
					<DrawerDescription render={<div />}>
						{person !== undefined && hasText(person.htmlUrl) ? (
							<InlineLink href={person.htmlUrl} external>
								{profile}
							</InlineLink>
						) : (
							profile
						)}
						{scope !== undefined && <p>{scope}</p>}
					</DrawerDescription>
				</div>
			</div>
		</DetailDrawerHeader>
	);
}
