import type { ReactElement, ReactNode } from "react";

import { LevelFacts } from "@/components/patterns/details/drawer/LevelFacts";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { Skeleton } from "@/components/ui/skeleton";

import { type PlaceIdentity, placeFacts, placeMark, placeStanding } from "./place-header-parts";

export interface PlacePageHeaderProps extends PlaceIdentity {
	/** `PageBack` for history, or `PageBackLink` for a fixed destination. */
	back?: ReactNode;
	/** The actions of the page, such as `LevelActions`. */
	actions?: ReactElement;
	/** The place is on the way. The header keeps its shape. */
	loading?: boolean;
}

/** A place as a page: the parts of `PlaceLevelHeader` in the same order, with more room. */
export function PlacePageHeader({
	back,
	actions,
	loading = false,
	...identity
}: PlacePageHeaderProps) {
	return (
		<PageHeader
			back={back}
			title={
				<span className="flex min-w-0 items-center gap-3">
					{placeMark(identity, loading)}
					{loading ? (
						<>
							<span className="sr-only">Loading {identity.kind.toLowerCase()}…</span>
							<Skeleton aria-hidden className="h-8 w-64 max-w-full" />
						</>
					) : (
						<span className="min-w-0">{identity.place.name}</span>
					)}
				</span>
			}
			status={loading ? undefined : placeStanding(identity)}
			description={
				loading ? (
					<Skeleton aria-hidden className="h-5 w-full max-w-xs" />
				) : (
					<LevelFacts facts={placeFacts(identity)} />
				)
			}
			actions={actions}
		/>
	);
}
