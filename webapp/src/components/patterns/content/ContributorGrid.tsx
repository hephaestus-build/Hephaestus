import type { ReactElement } from "react";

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
}

/** Link each person to their provider profile. The name and login stay visible without a photo. */
export function ContributorGrid({
	contributors,
	loading = false,
	layout = "comfortable",
	emptyState,
}: ContributorGridProps) {
	const compact = layout === "compact";
	const grid = compact
		? "grid grid-cols-2 gap-3 sm:grid-cols-4 md:grid-cols-6 lg:grid-cols-8 xl:grid-cols-10"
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
			{contributors.map(({ id, htmlUrl, avatarUrl, name, login }) => (
				<li key={id} className="min-w-0">
					<a
						href={htmlUrl}
						target="_blank"
						rel="noopener noreferrer"
						className={cn(
							tile,
							FOCUS_RING,
							"h-full rounded-lg transition-colors hover:bg-accent hover:text-accent-foreground",
						)}
					>
						<PersonAvatar className={avatar} person={{ avatarUrl, name, login }} />
						<span className="flex w-full flex-col gap-0.5 px-1 text-center text-xs leading-tight wrap-anywhere">
							<span className={cn("font-medium", !compact && "text-sm leading-tight")}>
								{name}
								<OutboundMark />
							</span>
							<span className="text-muted-foreground">@{login}</span>
						</span>
					</a>
				</li>
			))}
		</ul>
	);
}
