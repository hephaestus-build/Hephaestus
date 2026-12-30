import { Link } from "@tanstack/react-router";
import { ExpandIcon } from "lucide-react";
import { useRef, type ReactElement, type ReactNode } from "react";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { buttonVariants } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { personLevel } from "@/integrations/levels/level-kinds";
import { PersonLevelHeader } from "@/integrations/levels/PersonLevelHeader";
import type { PeoplePlace } from "@/integrations/places/people";
import { useFocusedShortcut } from "@/lib/keyboard-shortcuts";
import type { LoadState } from "@/lib/panel-state";
import type { DirectoryEntry } from "./PeopleDirectory";
import { PersonProfile, personIdentity, PersonState } from "./PersonPage";

/** Opens a person's accounts and memberships over the list. Use the arrow keys to move between rows. */
export function PersonDrawer({
	access,
	person,
	path,
	nested,
	places,
	selected,
	state,
	workLink,
	workspaceSlug,
	query,
	previous,
	next,
}: {
	person?: DirectoryEntry;
	path: LevelPath;
	nested: boolean;
	places: PeoplePlace[];
	selected?: PeoplePlace;
	state?: LoadState;
	access?: ReactNode;
	workLink?: ReactElement;
	workspaceSlug: string;
	query?: string;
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
					<>
						{workLink}
						<Link
							to="/w/$workspaceSlug/people/$personId"
							params={{ workspaceSlug, personId: person.id }}
							search={{ place: selected?.key, q: query }}
							aria-label="Open as page"
							className={buttonVariants({ size: "icon-sm", variant: "ghost" })}
						>
							<ExpandIcon aria-hidden />
						</Link>
					</>
				}
			/>
			<DrawerBody className="space-y-4 pt-2">
				{access}
				<PersonProfile person={person} places={places} selected={selected} />
			</DrawerBody>
		</div>
	);
}
