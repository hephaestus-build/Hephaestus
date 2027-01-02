import { CircleDotIcon, HistoryIcon, UsersRoundIcon } from "lucide-react";
import type { ReactNode } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import type { LevelFactList } from "@/components/patterns/details/drawer/LevelFacts";
import { StructurePicture, type PicturedStructure } from "@/domain/people/StructurePicture";
import { formatNumber } from "@/lib/numbers";
import { rendersContent } from "@/lib/react-node";

import { counted, levelMarkSkeleton } from "@/domain/items/levels/level-mark";
import { StructurePath, type StructurePathEntry } from "./StructurePath";

/** What a structure of a tool is, the same on a level and on a page. */
export interface StructureIdentity {
	/** The name and the picture, with the tool's mark. */
	structure: Pick<PicturedStructure, "name" | "icon" | "mark" | "avatarUrl">;
	/** The tool's own word for this kind of thing: "Repository", "Subgroup", "Channel". */
	kind: string;
	/** What holds it, outermost first, each with a link to its level. */
	parents?: StructurePathEntry[];
	/** The tool's own state in the tool's words, as badges: "Archived", "Private". */
	state?: ReactNode;
	/** How many people work in it. */
	people?: number;
	/** How much work is open in it. */
	openWork?: number;
	lastEvent?: Date;
}

export function structureMark({ structure }: StructureIdentity, loading: boolean) {
	return loading ? (
		levelMarkSkeleton()
	) : (
		<span className="flex size-10 shrink-0 items-center justify-center">
			<StructurePicture structure={structure} size="lg" />
		</span>
	);
}

/** After the name: the state, then on a line of its own what the structure is and where it sits. */
export function structureStanding({ kind, parents = [], state }: StructureIdentity) {
	return (
		<>
			{rendersContent(state) && state}
			<div className="flex min-w-0 basis-full items-center gap-1.5 text-sm text-muted-foreground">
				<span className="shrink-0">{kind}</span>
				{parents.length > 0 && (
					<>
						<span className="shrink-0">in</span>
						<div className="min-w-0 flex-1">
							<StructurePath parents={parents} />
						</div>
					</>
				)}
			</div>
		</>
	);
}

export function structureFacts({ people, openWork, lastEvent }: StructureIdentity): LevelFactList {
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
