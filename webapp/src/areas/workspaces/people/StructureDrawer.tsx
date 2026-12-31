import type { ReactNode } from "react";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { structureLevel } from "@/integrations/levels/level-kinds";
import { LevelActions } from "@/integrations/levels/LevelActions";
import { LevelNotAvailable } from "@/integrations/levels/LevelStates";
import { StructureLevelHeader } from "@/integrations/levels/StructureLevelHeader";
import { StructureRow } from "@/integrations/levels/StructureRow";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import type { PeoplePlace } from "@/integrations/places/people";
import { MembersNotVisible } from "./membership-details";

export function StructureContents({
	structure: place,
	roster,
}: {
	structure: PeoplePlace;
	roster?: ReactNode;
}) {
	const definition = place.tool.people?.places.get(place.kind);
	const Held = definition?.holds?.icon;
	if (
		place.membersVisible &&
		roster == null &&
		place.children.length === 0 &&
		place.holds.length === 0
	) {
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
								<StructureRow
									structure={child}
									link={<WorkLevelLink level={structureLevel(child.key)} />}
								/>
							</li>
						))}
					</ul>
				</section>
			)}
			{place.holds.length > 0 && (
				<section className="space-y-2">
					<h3 className="font-semibold">{definition?.holds?.title ?? place.tool.name}</h3>
					<ul className="grid gap-x-4 gap-y-1 @md/drawer-body:grid-cols-2">
						{place.holds.map((held) => (
							<li key={held.key} className="flex min-w-0 items-center gap-2">
								{Held && <Held aria-hidden size={16} className="shrink-0 text-muted-foreground" />}
								{held.href === undefined ? (
									<bdi className="min-w-0 wrap-anywhere">{held.name}</bdi>
								) : (
									<InlineLink external href={held.href} className="min-w-0 wrap-anywhere">
										<bdi>{held.name}</bdi>
									</InlineLink>
								)}
							</li>
						))}
					</ul>
				</section>
			)}
			{place.membersVisible ? (
				roster != null && (
					<section className="@container/people space-y-2">
						<h3 className="font-semibold">People</h3>
						{roster}
					</section>
				)
			) : (
				<MembersNotVisible />
			)}
		</div>
	);
}

/** Shows the teams or subgroups inside a membership, what it holds, and the people who belong to it. */
export function StructureDrawer({
	setup,
	structure: place,
	path,
	nested,
	onSelect,
	places,
	roster,
}: {
	setup?: ReactNode;
	structure?: PeoplePlace;
	path: LevelPath;
	nested: boolean;
	onSelect: (key: string) => void;
	places: PeoplePlace[];
	roster?: ReactNode;
}) {
	if (!place) {
		return (
			<div className="contents" data-agent-hidden>
				<LevelHeader path={path} nested={nested} current="Membership" />
				<DrawerBody>
					<LevelNotAvailable what="membership" />
				</DrawerBody>
			</div>
		);
	}
	const parents = [];
	let parent = places.find((p) => p.children.includes(place));
	while (parent) {
		const { key, name } = parent;
		parents.unshift({ key, name, link: <WorkLevelLink level={structureLevel(key)} /> });
		parent = places.find((p) => p.children.some((child) => child.key === key));
	}
	const kind = place.tool.people?.places.get(place.kind)?.name ?? place.tool.name;
	return (
		<div className="contents" data-agent-hidden>
			<StructureLevelHeader
				path={path}
				nested={nested}
				kind={kind}
				structure={{ ...place, mark: place.tool.mark }}
				parents={parents}
				actions={
					<LevelActions
						only={{ kind: kind.toLowerCase(), onSelect: () => onSelect(place.key) }}
						tool={
							place.href === undefined
								? undefined
								: { href: place.href, name: place.tool.name, mark: place.tool.mark }
						}
					/>
				}
			/>
			<DrawerBody className="@container/drawer-body space-y-4 pt-2">
				{setup}
				<StructureContents structure={place} roster={roster} />
			</DrawerBody>
		</div>
	);
}
