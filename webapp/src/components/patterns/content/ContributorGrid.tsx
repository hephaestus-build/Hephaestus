import type { ReactElement } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import { cn } from "cn";
import type { Contributor } from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { FOCUS_RING } from "@/components/ui/focus";
import { OutboundMark } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { AccountRef } from "@/integrations/items/AccountRef";
import { avatarOfSize } from "@/lib/avatar";
import { projectHost } from "@/runtime/tool-navigation";

interface ContributorGridProps {
	contributors: readonly Contributor[];
	/** Reserve room for the first set of profiles. */
	loading?: boolean;
	/** `card` fits many people into a team card. `page` has the picture beside the name. */
	layout?: "card" | "page";
	/** Omit when a nested team or the surrounding page already explains an empty list. */
	emptyState?: ReactElement | undefined;
}

const LAYOUTS = {
	card: {
		grid: "grid-cols-2 gap-3 sm:grid-cols-4 md:grid-cols-6 lg:grid-cols-8 xl:grid-cols-10",
		tile: "flex-col items-center gap-1 rounded-lg p-1",
		link: "h-full hover:bg-accent hover:text-accent-foreground",
		avatar: "size-12",
		words: "px-1 text-center wrap-anywhere",
		name: "font-medium",
	},
	page: {
		grid: "grid-cols-2 gap-x-4 gap-y-4 @2xl/surface:grid-cols-4",
		tile: "items-center gap-3 rounded-lg",
		link: "hover:text-highlight",
		avatar: "size-9",
		words: "wrap-anywhere",
		name: "text-sm font-medium",
	},
} as const;

/** The larger of the two layouts on a screen with two pixels per point. */
const PICTURE_PIXELS = 96;

/** Link each person to their provider profile. The name stays visible without a photo. */
export function ContributorGrid({
	contributors,
	loading = false,
	layout = "card",
	emptyState,
}: ContributorGridProps) {
	const look = LAYOUTS[layout];
	const grid = cn("grid", look.grid);
	const tile = cn("flex min-w-0", look.tile);

	if (loading) {
		return (
			<LoadingRegion label="Loading contributors…">
				<div className={grid}>
					{Array.from({ length: layout === "card" ? 4 : 8 }, (_, index) => (
						<div key={index} className={tile} aria-hidden>
							<Skeleton className={cn(look.avatar, "shrink-0 rounded-full")} />
							<div className="space-y-1.5">
								<Skeleton className="h-3 w-16" />
								<Skeleton className="h-2 w-12" />
							</div>
						</div>
					))}
				</div>
			</LoadingRegion>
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
						className={cn(tile, FOCUS_RING, "transition-colors", look.link)}
					>
						<PersonAvatar
							className={look.avatar}
							person={{ avatarUrl: avatarOfSize(avatarUrl, PICTURE_PIXELS), name, login }}
						/>
						<span className={cn("flex w-full min-w-0 flex-col text-xs", look.words)}>
							<span className={look.name}>
								{name}
								<OutboundMark wordsOnly />
							</span>
							<AccountRef
								provider={projectHost.provider}
								name={`@${login}`}
								className={cn("text-muted-foreground", layout === "card" && "justify-center")}
							/>
						</span>
					</a>
				</li>
			))}
		</ul>
	);
}
