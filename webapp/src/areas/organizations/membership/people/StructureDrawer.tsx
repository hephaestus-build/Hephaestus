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
import type { Structure } from "@/integrations/people/structure";
import { structureView } from "@/integrations/people/structure-tree";
import { MembersNotVisible } from "./membership-details";

export function StructureContents({
	structure,
	roster,
}: {
	structure: Structure;
	roster?: ReactNode;
}) {
	const definition = structureView(structure);
	const Held = definition?.holds?.icon;
	if (
		structure.membersVisible &&
		roster == null &&
		structure.children.length === 0 &&
		structure.holds.length === 0
	) {
		return null;
	}
	return (
		<div className="space-y-6">
			{structure.children.length > 0 && (
				<section className="space-y-2">
					<h3 className="font-semibold">{definition?.children ?? structure.tool.name}</h3>
					<ul className="grid gap-x-4 gap-y-1 @md/drawer-body:grid-cols-2">
						{structure.children.map((child) => (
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
			{structure.holds.length > 0 && (
				<section className="space-y-2">
					<h3 className="font-semibold">{definition?.holds?.title ?? structure.tool.name}</h3>
					<ul className="grid gap-x-4 gap-y-1 @md/drawer-body:grid-cols-2">
						{structure.holds.map((held) => (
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
			{structure.membersVisible ? (
				roster != null && (
					<section className="@container/people space-y-2">
						<h3 className="font-semibold">People</h3>
						{roster}
					</section>
				)
			) : (
				<MembersNotVisible structure={structure} />
			)}
		</div>
	);
}

/** Shows the teams or subgroups inside a membership, what it holds, and the people who belong to it. */
export function StructureDrawer({
	setup,
	structure,
	path,
	nested,
	onSelect,
	structures,
	roster,
}: {
	setup?: ReactNode;
	structure?: Structure;
	path: LevelPath;
	nested: boolean;
	onSelect: (key: string) => void;
	structures: Structure[];
	roster?: ReactNode;
}) {
	if (!structure) {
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
	let parent = structures.find((p) => p.children.includes(structure));
	while (parent) {
		const { key, name } = parent;
		parents.unshift({ key, name, link: <WorkLevelLink level={structureLevel(key)} /> });
		parent = structures.find((p) => p.children.some((child) => child.key === key));
	}
	const kind = structureView(structure)?.name ?? structure.tool.name;
	return (
		<div className="contents" data-agent-hidden>
			<StructureLevelHeader
				path={path}
				nested={nested}
				kind={kind}
				structure={{ ...structure, mark: structure.tool.mark }}
				parents={parents}
				actions={
					<LevelActions
						only={{ kind: kind.toLowerCase(), onSelect: () => onSelect(structure.key) }}
						tool={
							structure.href === undefined
								? undefined
								: { href: structure.href, name: structure.tool.name, mark: structure.tool.mark }
						}
					/>
				}
			/>
			<DrawerBody className="@container/drawer-body space-y-4 pt-2">
				{setup}
				<StructureContents structure={structure} roster={roster} />
			</DrawerBody>
		</div>
	);
}
