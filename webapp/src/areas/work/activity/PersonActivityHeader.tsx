import { DetailDrawerHeader } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/ladder";

import { activityPersonName, type ActivityPersonIdentity } from "./activity-people-rows";

/** The available profile identity, shared by public and member person levels. */
export function PersonActivityHeader({
	nested,
	path,
	person,
	loading = false,
	scope,
}: {
	nested?: boolean;
	path: LevelPath;
	person?: ActivityPersonIdentity;
	loading?: boolean;
	scope?: string;
}) {
	const name = activityPersonName(person);
	const fallback = loading ? (
		<>
			<span className="sr-only">Loading person…</span>
			<Skeleton className="h-8 w-40 max-w-full" />
		</>
	) : (
		name
	);
	return (
		<DetailDrawerHeader nested={nested} path={path} current={name}>
			<DrawerTitle
				aria-label={person ? refText(person.reference, "placed") : undefined}
				size="lg"
				className="min-w-0"
			>
				{person ? <ItemReference to={person.reference} level="placed" /> : fallback}
			</DrawerTitle>
			{scope !== undefined && <DrawerDescription>{scope}</DrawerDescription>}
		</DetailDrawerHeader>
	);
}
