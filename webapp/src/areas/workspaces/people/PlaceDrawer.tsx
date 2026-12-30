import type { ReactNode } from "react";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { placeLevel } from "@/integrations/levels/level-kinds";
import type { PeoplePlace } from "@/integrations/places/people";
import { PlacePicture } from "@/integrations/places/Where";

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
									render={<DetailStackLink entry={placeLevel(child.key)} />}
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
	work,
	roster,
}: {
	place?: PeoplePlace;
	path: LevelPath;
	nested: boolean;
	onSelect: (key: string) => void;
	work?: ReactNode;
	roster?: ReactNode;
}) {
	if (!place) {
		return (
			<div className="contents" data-agent-hidden>
				<LevelHeader path={path} nested={nested} current="Unavailable" />
			</div>
		);
	}
	const kind = place.tool.people?.places.get(place.kind)?.name ?? place.tool.name;
	return (
		<div className="contents" data-agent-hidden>
			<LevelHeader
				path={path}
				nested={nested}
				current={kind}
				title={place.name}
				mark={<PlacePicture place={place} size="lg" />}
				description={place.tool.name}
				aside={
					<div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm">
						{work}
						<InlineLink onClick={() => onSelect(place.key)}>
							Show only this {kind.toLowerCase()}
						</InlineLink>
						{place.href !== undefined && (
							<InlineLink href={place.href} external>
								Open in {place.tool.name}
							</InlineLink>
						)}
					</div>
				}
			/>
			<DrawerBody className="@container/drawer-body pt-2">
				<PlaceContents place={place} roster={roster} />
			</DrawerBody>
		</div>
	);
}
