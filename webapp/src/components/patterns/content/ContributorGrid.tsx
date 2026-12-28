import type { ComponentPropsWithoutRef, ReactElement } from "react";

import { cn } from "cn";
import type { Contributor } from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { FOCUS_RING } from "@/components/ui/focus";
import { OutboundMark } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";

interface ContributorGridProps {
	contributors: readonly Contributor[];
	/** Reserve room for the first set of profiles. */
	loading?: boolean;
	/** Compact fits a team card. Comfortable gives contributors more room on a full page. */
	layout?: "compact" | "comfortable";
	/** Omit when a nested team or the surrounding page already explains an empty list. */
	emptyState?: ReactElement | undefined;
	renderLink?: (person: Contributor, props: ComponentPropsWithoutRef<"a">) => ReactElement;
}

/** Link each person to their provider profile. The name and login stay visible without a photo. */
export function ContributorGrid({
	contributors,
	loading = false,
	layout = "comfortable",
	emptyState,
	renderLink,
}: ContributorGridProps) {
	const compact = layout === "compact";
	const grid = compact
		? "grid grid-cols-2 gap-3 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-6"
		: "grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-6 xl:grid-cols-8";
	const tile = cn("flex min-w-0 flex-col items-center", compact ? "gap-1 p-1" : "gap-2 p-2");
	const avatar = compact ? "size-12" : "size-16";

	if (loading) {
		return (
			<div className={grid} aria-busy>
				{Array.from({ length: compact ? 4 : 10 }, (_, index) => (
					<div key={index} className={tile} aria-hidden>
						<Skeleton className={cn(avatar, "rounded-full")} />
						<Skeleton className="h-3 w-16 max-w-full" />
						<Skeleton className="h-2 w-12 max-w-full" />
					</div>
				))}
			</div>
		);
	}

	if (contributors.length === 0) {
		return emptyState ?? null;
	}

	return (
		<ul className={grid}>
			{contributors.map((person) => {
				const className = cn(
					tile,
					FOCUS_RING,
					"h-full rounded-lg transition-colors hover:bg-accent hover:text-accent-foreground",
				);
				const content = (mark?: ReactElement) => (
					<>
						<PersonAvatar className={avatar} person={person} />
						<span className="flex w-full flex-col gap-0.5 px-1 text-center text-xs leading-tight wrap-anywhere">
							<span
								title={compact ? person.name : undefined}
								className={cn(
									"font-medium",
									compact ? "relative truncate" : "text-sm leading-tight",
								)}
							>
								{person.name}
								{mark}
							</span>
							<span
								title={compact ? `@${person.login}` : undefined}
								className={cn("text-muted-foreground", compact && "truncate")}
							>
								@{person.login}
							</span>
						</span>
					</>
				);
				return (
					<li key={person.id} className="min-w-0">
						{renderLink ? (
							renderLink(person, { className, children: content() })
						) : (
							<a
								href={person.htmlUrl}
								target="_blank"
								rel="noopener noreferrer"
								className={className}
							>
								{content(<OutboundMark />)}
							</a>
						)}
					</li>
				);
			})}
		</ul>
	);
}
