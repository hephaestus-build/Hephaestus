import { BriefcaseBusinessIcon, FilterIcon } from "lucide-react";
import type { ReactNode } from "react";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { placeLevel } from "@/integrations/levels/level-kinds";
import { LevelActions } from "@/integrations/levels/LevelActions";
import { LevelEmpty } from "@/integrations/levels/LevelStates";
import { PlaceLevelHeader } from "@/integrations/levels/PlaceLevelHeader";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import type { PeoplePlace } from "@/integrations/places/people";
import { PlacePicture } from "@/integrations/places/Where";
import { workAddress } from "./people-address";

export function PlaceContents({ place, roster }: { place: PeoplePlace; roster?: ReactNode }) {
	const definition = place.tool.people?.places.get(place.kind);
	if (roster == null && place.children.length === 0) {
		return null;
	}
	return (
		<div className="space-y-6">
			{place.children.length > 0 && (
				<section className="space-y-2">
					<h3 className="font-semibold">{definition?.children ?? place.tool.name}</h3>
					<ul className="grid gap-x-4 gap-y-1 @md/drawer-body:grid-cols-2">
						{place.children.map((child) => (
							<li key={child.key} className="min-w-0">
								<InlineLink
									className="inline-flex min-h-9 items-center"
									tone="action"
									render={<WorkLevelLink level={placeLevel(child.key)} />}
								>
									<PlacePicture place={child} />
									<bdi className="min-w-0 wrap-anywhere">{child.name}</bdi>
								</InlineLink>
							</li>
						))}
					</ul>
				</section>
			)}
			{roster != null && (
				<section className="@container/people space-y-2">
					<h3 className="font-semibold">People</h3>
					{roster}
				</section>
			)}
		</div>
	);
}

/** Shows the teams, subgroups or channels inside a membership and the people who belong to it. */
export function PlaceDrawer({
	place,
	path,
	nested,
	onSelect,
	workspaceSlug,
	places,
	roster,
}: {
	place?: PeoplePlace;
	path: LevelPath;
	nested: boolean;
	onSelect: (key: string) => void;
	workspaceSlug: string;
	places: PeoplePlace[];
	roster?: ReactNode;
}) {
	if (!place) {
		return (
			<div className="contents" data-agent-hidden>
				<LevelHeader path={path} nested={nested} current="Membership" />
				<DrawerBody>
					<LevelEmpty title="Unavailable" />
				</DrawerBody>
			</div>
		);
	}
	const parents = [];
	let parent = places.find((p) => p.children.includes(place));
	while (parent) {
		const { key, name } = parent;
		parents.unshift({ key, name, link: <WorkLevelLink level={placeLevel(key)} /> });
		parent = places.find((p) => p.children.some((child) => child.key === key));
	}
	const kind = place.tool.people?.places.get(place.kind)?.name ?? place.tool.name;
	return (
		<div className="contents" data-agent-hidden>
			<PlaceLevelHeader
				path={path}
				nested={nested}
				kind={kind}
				place={{ ...place, mark: place.tool.mark }}
				parents={parents}
				actions={
					<LevelActions
						tool={
							place.href === undefined
								? undefined
								: { href: place.href, name: place.tool.name, mark: place.tool.mark }
						}
						actions={[
							{
								label: `Show only this ${kind.toLowerCase()}`,
								icon: FilterIcon,
								onSelect: () => onSelect(place.key),
							},
							{
								label: `Work in ${place.name}`,
								icon: BriefcaseBusinessIcon,
								render: <a href={workAddress(workspaceSlug, { place: place.key })} />,
							},
						]}
					/>
				}
			/>
			<DrawerBody className="@container/drawer-body pt-2">
				<PlaceContents place={place} roster={roster} />
			</DrawerBody>
		</div>
	);
}
