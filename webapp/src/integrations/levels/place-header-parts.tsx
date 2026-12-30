import { CircleDotIcon, HistoryIcon, UsersRoundIcon } from "lucide-react";
import type { ReactNode } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import type { LevelFactList } from "@/components/patterns/details/drawer/LevelFacts";
import { PlacePicture, type WherePlace } from "@/integrations/places/Where";
import { formatNumber } from "@/lib/numbers";
import { rendersContent } from "@/lib/react-node";

import { counted, levelMarkSkeleton } from "./level-mark";
import { PlacePath, type PlacePathPlace } from "./PlacePath";

/** What a place is, the same on a level and on a page. */
export interface PlaceIdentity {
	/** The name and the picture of the place, with its tool's mark. */
	place: Pick<WherePlace, "name" | "icon" | "mark" | "avatarUrl">;
	/** The tool's own word for this kind of place: "Repository", "Subgroup", "Channel". */
	kind: string;
	/** The places around it, outermost first, each with a link to its level. */
	parents?: PlacePathPlace[];
	/** The tool's own state in the tool's words, as badges: "Archived", "Private". */
	state?: ReactNode;
	/** How many people work in the place. */
	people?: number;
	/** How much work is open in the place. */
	openWork?: number;
	lastEvent?: Date;
}

export function placeMark({ place }: PlaceIdentity, loading: boolean) {
	return loading ? (
		levelMarkSkeleton()
	) : (
		<span className="flex size-10 shrink-0 items-center justify-center">
			<PlacePicture place={{ ...place, key: place.name }} size="lg" />
		</span>
	);
}

/** After the name: the state, then on a line of its own what the place is and where it sits. */
export function placeStanding({ kind, parents = [], state }: PlaceIdentity) {
	return (
		<>
			{rendersContent(state) && state}
			<div className="flex min-w-0 basis-full items-center gap-1.5 text-sm text-muted-foreground">
				<span className="shrink-0">{kind}</span>
				{parents.length > 0 && (
					<>
						<span className="shrink-0">in</span>
						<div className="min-w-0 flex-1">
							<PlacePath places={parents} />
						</div>
					</>
				)}
			</div>
		</>
	);
}

export function placeFacts({ people, openWork, lastEvent }: PlaceIdentity): LevelFactList {
	return [
		people === undefined
			? undefined
			: { label: "People", icon: UsersRoundIcon, value: counted(people, "person", "people") },
		openWork === undefined
			? undefined
			: { label: "Open work", icon: CircleDotIcon, value: `${formatNumber(openWork)} open` },
		lastEvent === undefined
			? undefined
			: { label: "Last activity", icon: HistoryIcon, value: <RelativeTime value={lastEvent} /> },
	];
}
