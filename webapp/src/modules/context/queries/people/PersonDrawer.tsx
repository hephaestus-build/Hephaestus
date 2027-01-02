import { Link } from "@tanstack/react-router";
import { useRef, type ReactElement, type ReactNode } from "react";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { DrawerBody } from "@/components/ui/drawer";
import { personLevel } from "@/domain/items/levels/level-kinds";
import type { Structure } from "@/domain/people/structure";
import { useFocusedShortcut } from "@/lib/hooks/use-focused-shortcut";
import type { LoadState } from "@/lib/panel-state";
import { type PeopleException, searchFor } from "@/modules/context/entities/people/people-address";
import { LevelActions } from "@/modules/context/queries/levels/LevelActions";
import { PersonLevelHeader } from "@/modules/context/queries/PersonLevelHeader";
import type { DirectoryEntry } from "./directory";
import { PersonProfile, personIdentity, PersonState } from "./PersonPage";

/** Opens a person's accounts and memberships over the list. Use the arrow keys to move between rows. */
export function PersonDrawer({
	access,
	person,
	path,
	nested,
	structures,
	selected,
	state,
	workLink,
	workspaceSlug,
	query,
	show,
	previous,
	next,
}: {
	person?: DirectoryEntry;
	path: LevelPath;
	nested: boolean;
	structures: Structure[];
	selected?: Structure;
	state?: LoadState;
	access?: ReactNode;
	workLink?: ReactElement;
	workspaceSlug: string;
	query?: string;
	/** The group that the list is narrowed to, so that the person's page leads back to it. */
	show?: PeopleException;
	previous?: DirectoryEntry;
	next?: DirectoryEntry;
}) {
	const region = useRef<HTMLDivElement>(null);
	const up = useRef<HTMLAnchorElement>(null);
	const down = useRef<HTMLAnchorElement>(null);
	useFocusedShortcut(region, previous ? "ArrowUp" : null, () => up.current?.click(), {
		allowInInput: false,
	});
	useFocusedShortcut(region, next ? "ArrowDown" : null, () => down.current?.click(), {
		allowInInput: false,
	});
	if (!person) {
		return (
			<div className="contents" data-agent-hidden>
				{state?.status === "loading" ? (
					<PersonLevelHeader path={path} nested={nested} loading name="" accounts={[]} />
				) : (
					<LevelHeader path={path} nested={nested} current="Person" />
				)}
				<DrawerBody>
					<PersonState state={state} />
				</DrawerBody>
			</div>
		);
	}
	return (
		<div className="contents" data-agent-hidden ref={region}>
			<PersonLevelHeader
				path={path}
				nested={nested}
				{...personIdentity(person)}
				step={
					previous || next
						? {
								noun: "person",
								previous: previous && (
									<DetailStackLink ref={up} entry={personLevel(previous.id)} swap />
								),
								next: next && <DetailStackLink ref={down} entry={personLevel(next.id)} swap />,
							}
						: undefined
				}
				actions={
					<LevelActions
						work={workLink}
						page={
							<Link
								to="/w/$workspaceSlug/people/$personId"
								params={{ workspaceSlug, personId: person.id }}
								search={{ ...searchFor(selected?.key), q: query, show }}
							/>
						}
					/>
				}
			/>
			<DrawerBody className="space-y-4 pt-2">
				{access}
				<PersonProfile person={person} structures={structures} selected={selected} />
			</DrawerBody>
		</div>
	);
}
