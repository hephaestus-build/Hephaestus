import {
	getPersonOptions,
	listPeopleInfiniteOptions,
	listPeopleOptions,
} from "@/api/@tanstack/react-query.gen";
import type { GetPersonData } from "@/api/types.gen";
import type { PeopleException } from "@/modules/context/entities/people/people-address";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";

export const personDetails = (path: GetPersonData["path"]) => getPersonOptions({ path });

// A hidden member is shown again under Members, so only people with no membership come here.
export const hiddenPeopleOptions = (workspaceSlug: string) =>
	listPeopleInfiniteOptions({
		path: { workspaceSlug },
		query: { hidden: true, withoutMembership: true, size: 50 },
	});

/** One page of people. The memberships of a page are one read per tool, and it takes 50 people at most. */
export const PEOPLE_PAGE = 40;

export const directoryFilters = (q?: string) => ({
	automated: false,
	q: q?.trim() === "" ? undefined : q?.trim(),
	size: PEOPLE_PAGE,
});

/** The people for whom one thing is not set up. `tools` are the connected tools of the workspace. */
export interface Narrowed {
	exception: PeopleException;
	tools: readonly string[];
}

/**
 * The list of one exception, or none where it cannot be asked: without a connected tool no account
 * can be missing, and a filter without a tool would list everybody under the name of the exception.
 */
export function narrowedTo(
	exception: PeopleException,
	tools: readonly string[],
): Narrowed | undefined {
	return exception === "accounts-without-member" || tools.length > 0
		? { exception, tools }
		: undefined;
}

/** What the people list takes for an exception. The server gives `unlinked` only to a member admin. */
function exceptionFilter({ exception, tools }: Narrowed) {
	return exception === "accounts-without-member"
		? { withoutMembership: true }
		: { unlinked: [...tools] };
}

export function peopleRead(workspaceSlug: string, q?: string, narrowed?: Narrowed) {
	const path = { workspaceSlug };
	return {
		...listPeopleInfiniteOptions({
			path,
			// The page has no way to show hidden people, so an admin gets the list that everybody gets.
			query: { ...directoryFilters(q), hidden: false, ...(narrowed && exceptionFilter(narrowed)) },
		}),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
}

/** How many names a group of the strip shows before "and more". */
const NAMES = 3;

/** The first people of one exception, for the strip above the list. */
export function exceptionRead(workspaceSlug: string, narrowed: Narrowed) {
	return listPeopleOptions({
		path: { workspaceSlug },
		query: { automated: false, hidden: false, size: NAMES, ...exceptionFilter(narrowed) },
	});
}
