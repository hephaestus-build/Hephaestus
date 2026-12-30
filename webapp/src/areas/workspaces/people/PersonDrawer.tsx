import { Link } from "@tanstack/react-router";
import { ChevronUpIcon, ChevronDownIcon, ExpandIcon } from "lucide-react";
import { useRef, type ReactNode } from "react";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
import { buttonVariants } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { personLevel } from "@/integrations/levels/level-kinds";
import type { PeoplePlace } from "@/integrations/places/people";
import { useFocusedShortcut } from "@/lib/keyboard-shortcuts";
import type { LoadState } from "@/lib/panel-state";
import type { DirectoryEntry } from "./PeopleDirectory";
import { PersonProfile } from "./PersonPage";

/** Opens a person's accounts and memberships over the list. Use the arrow keys to move between rows. */
export function PersonDrawer({
	person,
	path,
	nested,
	places,
	selected,
	state,
	work,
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
	work?: ReactNode;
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
				<LevelHeader
					path={path}
					nested={nested}
					current={state?.status === "loading" ? "Person" : "Person unavailable"}
					loading={state?.status === "loading"}
				/>
				{state?.status === "error" && (
					<DrawerBody>
						<QueryErrorAlert title="Couldn’t load this person" {...state} />
					</DrawerBody>
				)}
			</div>
		);
	}
	return (
		<div className="contents" data-agent-hidden ref={region}>
			<LevelHeader
				path={path}
				nested={nested}
				current="Person"
				title={person.name}
				mark={<PersonAvatar person={person} size="lg" />}
				aside={
					<div className="flex items-center gap-2">
						{previous && (
							<DetailStackLink
								ref={up}
								entry={personLevel(previous.id)}
								swap
								aria-label="Previous person"
								className={buttonVariants({ size: "icon-sm", variant: "ghost" })}
							>
								<ChevronUpIcon aria-hidden />
							</DetailStackLink>
						)}
						{next && (
							<DetailStackLink
								ref={down}
								entry={personLevel(next.id)}
								swap
								aria-label="Next person"
								className={buttonVariants({ size: "icon-sm", variant: "ghost" })}
							>
								<ChevronDownIcon aria-hidden />
							</DetailStackLink>
						)}
						{work}
						<Link
							to="/w/$workspaceSlug/people/$personId"
							params={{ workspaceSlug, personId: person.id }}
							search={{ place: selected?.key, q: query }}
							aria-label="Open as page"
							className={buttonVariants({ size: "icon-sm", variant: "ghost" })}
						>
							<ExpandIcon aria-hidden />
						</Link>
					</div>
				}
			/>
			<DrawerBody className="pt-2">
				<PersonProfile person={person} places={places} selected={selected} />
			</DrawerBody>
		</div>
	);
}
