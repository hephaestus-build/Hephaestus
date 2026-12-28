import { isRecord } from "@/lib/is-record";

/** The part of a generated query key that says whose data, and of which kinds, a read is. */
interface SubjectKey {
	queryKey: readonly [
		{ _id?: string; path?: { workspaceSlug?: string; userId?: number }; query?: object },
	];
}

interface Subject {
	operation?: string;
	workspaceSlug: string;
	userId?: number;
	login?: string;
	teamId?: number;
	team?: string;
	hidden?: boolean;
	former?: boolean;
	filter?: string;
	accountId?: string;
	repo?: readonly string[];
	kinds?: readonly string[];
}

/**
 * While another range loads, what is on screen stays — marked stale — rather than blanking the
 * page. Only the same subject's figures may stand in: another workspace's, team's, person's,
 * repositories' or category's never do, and the region shows its skeleton instead.
 */
export function keepSameSubject({
	operation,
	workspaceSlug,
	userId,
	login,
	teamId,
	team,
	hidden,
	former,
	filter,
	accountId,
	repo = [],
	kinds = [],
}: Subject) {
	return <TData>(previous: TData | undefined, previousQuery: SubjectKey | undefined) => {
		const key = previousQuery?.queryKey[0];
		const query = isRecord(key?.query) ? key.query : {};
		const same =
			(operation === undefined || key?._id === operation) &&
			key?.path?.workspaceSlug === workspaceSlug &&
			key.path.userId === userId &&
			query.login === login &&
			query.teamId === teamId &&
			query.team === team &&
			query.hidden === hidden &&
			query.former === former &&
			query.filter === filter &&
			query.accountId === accountId &&
			listOf(query.repo) === repo.join(",") &&
			listOf(query.kinds) === kinds.join(",");
		return same ? previous : undefined;
	};
}

function listOf(value: unknown): string {
	return Array.isArray(value) ? value.join(",") : "";
}
