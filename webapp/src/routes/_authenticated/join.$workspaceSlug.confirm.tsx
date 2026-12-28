import {
	CancelledError,
	type QueryClient,
	useMutation,
	useQueryClient,
} from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useEffect, useRef, useState } from "react";
import { z } from "zod";

import {
	joinTeamProjectMutation,
	listWorkspacesOptions,
	listWorkspacesQueryKey,
	previewTeamProjectJoinMutation,
} from "@/api/@tanstack/react-query.gen";
import { joinTeamProject } from "@/api/sdk.gen";
import type { TeamProjectDisclosure } from "@/api/types.gen";
import {
	TeamProjectJoinPage,
	type TeamProjectJoinProblem,
	type TeamProjectJoinState,
} from "@/areas/workspaces/team-projects/TeamProjectJoinPage";
import { pageTitle } from "@/lib/page-title";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { currentUserQueryOptions } from "@/runtime/auth/guard";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

import {
	forgetJoinToken,
	joinEntry,
	readJoinToken,
	rememberJoin,
} from "@/routes/-team-project-join-token";

/**
 * What a join leaves in place of the token. The generated `zTeamProjectJoin` would load every generated schema with
 * this page. The page skips a fact that it does not know, so a fact needs only to be a string.
 */
const joinedSchema = z.object({
	arrival: z.uuid(),
	accountId: z.string(),
	joined: z.object({
		disclosures: z.array(z.custom<TeamProjectDisclosure>((value) => typeof value === "string")),
		joinedAt: z.iso.datetime({ offset: true }).pipe(z.coerce.date()),
		name: z.string(),
		teamId: z.uuid(),
		workspace: z.object({ name: z.string(), slug: z.string() }),
	}),
});

/**
 * The answer of the join that this arrival made, so that a reload of the page still says that the person joined. Only
 * the account that joined reads it: another account at the same address would see a claim about someone else.
 */
const readJoined = (
	workspaceSlug: string,
	arrival: string | undefined,
	accountId: string | undefined,
) => {
	const held = joinedSchema.safeParse(joinEntry(workspaceSlug)).data;
	return held !== undefined && held.arrival === arrival && held.accountId === accountId
		? held.joined
		: undefined;
};

/**
 * The read that a join changes and that can still be fresh: the Teams page lists the person's team projects. A team
 * page that answered not found before the join holds an error, which the query reads again when the page opens.
 */
const READS_A_JOIN_CHANGES: ReadonlySet<string> = new Set(["listMyTeamProjects"]);

/** A malformed token and a link that leads nowhere get the same answer. */
const refuses = (error: unknown) => {
	const status = problemStatusOf(error);
	return status === 400 || status === 404;
};

const NO_ANSWER = "The server did not confirm your membership.";

/**
 * What a join that failed says. A server answer below 500 rejected the change, so the person did not join. No answer,
 * or a server failure, can come after the server committed the join, so the page does not claim that the person did
 * not join. A later answer below 500 does not undo that doubt: the earlier attempt may have joined the person, so
 * `unconfirmedBefore` keeps the page from claiming that they did not, and from showing the server's detail of that
 * later answer. Joining again is safe: the server answers a
 * repeat with the same membership.
 */
const joinProblemOf = (error: unknown, unconfirmedBefore: boolean): TeamProjectJoinProblem => {
	const status = problemStatusOf(error);
	const answered = status !== undefined && status < 500;
	if (answered && !unconfirmedBefore) {
		return {
			kind: "rejected",
			message: problemDetailOf(error, "Try joining the team project again."),
		};
	}
	// The detail of an answer below 500 may say that the join was rejected, under a title that says it is not known.
	return {
		kind: "unconfirmed",
		message: answered ? NO_ANSWER : problemDetailOf(error, NO_ANSWER),
	};
};

/**
 * Reads the workspace list fresh, after a join. The person may be a workspace member only now. The workspace gate
 * reads this list, so read it before the page links to the workspace: nothing observes it here, and an invalidation
 * alone would leave the old list for the gate, which sends a non-member to another workspace.
 * A read that began before the join shares its request with a new one, and its answer can lack the new workspace, so
 * that read stops first. Another join's answer can stop this read in turn. A stopped read rejects when no list is
 * cached, and otherwise resolves with the list from before it began, so only a rise of the query's update count shows
 * that a read ended. A read that starts after this join's answer cannot lack the new workspace, so a stopped read
 * starts again without stopping others: two joins that stopped each other's reads would never read. Any other
 * failure ends the wait, because the join itself succeeded.
 * Each pass marks the list stale first. The query treats a list as fresh when its update time lies after the clock,
 * as after the clock stepped back, and then it reads nothing and the update count stays: the loop would spin in
 * microtasks and freeze the tab.
 */
async function readWorkspacesAfterJoin(queryClient: QueryClient) {
	const queryKey = listWorkspacesQueryKey();
	await queryClient.cancelQueries({ queryKey });
	let stopped = true;
	while (stopped) {
		await queryClient.invalidateQueries({ queryKey, refetchType: "none" });
		const updatesBefore = queryClient.getQueryState(queryKey)?.dataUpdateCount;
		stopped = await queryClient
			.query({ ...listWorkspacesOptions(), staleTime: 0, retry: false })
			.then(() => queryClient.getQueryState(queryKey)?.dataUpdateCount === updatesBefore)
			.catch((error: unknown) => error instanceof CancelledError);
	}
}

/**
 * The join page that a team project join link opens through its public entry, `/join/<workspaceSlug>`. That entry
 * moved the link's token into this tab's storage, so this address holds no secret. The page sits outside the
 * workspace layout because that layout sends a person who is not a member of the workspace away.
 */
export const Route = createFileRoute("/_authenticated/join/$workspaceSlug/confirm")({
	staticData: { surface: "auth" },
	// Which opening of a link stored the token: a second link to the same workspace is a new arrival.
	validateSearch: (search): { arrival?: string } => ({
		arrival: typeof search.arrival === "string" ? search.arrival : undefined,
	}),
	head: () => ({
		meta: [
			{ title: pageTitle("Join a team project") },
			{ name: "robots", content: "noindex, nofollow" },
		],
	}),
	component: TeamProjectJoinRoute,
});

function TeamProjectJoinRoute() {
	const { workspaceSlug } = Route.useParams();
	const { arrival } = Route.useSearch();
	// A second link to the same workspace starts fresh, without the last link's preview or join.
	return (
		<TeamProjectJoinFlow
			key={`${workspaceSlug}:${arrival ?? ""}`}
			workspaceSlug={workspaceSlug}
			arrival={arrival}
		/>
	);
}

function TeamProjectJoinFlow({
	workspaceSlug,
	arrival,
}: {
	workspaceSlug: string;
	arrival: string | undefined;
}) {
	const queryClient = useQueryClient();
	// The sign-in gate of `_authenticated` has read the account into the cache before this page renders. `useAuth` can
	// still answer nothing on that first render, because its observer is told one tick later.
	const [accountId] = useState(() => {
		const id = queryClient.getQueryData(currentUserQueryOptions().queryKey)?.id;
		return id === undefined ? undefined : String(id);
	});
	// Read once per arrival: forgetting the token after the join must not change what this arrival shows. It is
	// missing when none was stored, when it outlived its lifetime, when a newer link replaced it, and when a link
	// without a token cleared it.
	const [token] = useState(() => readJoinToken(workspaceSlug, arrival));
	// A reload after the join finds the join's answer in place of the token. Read once, like the token. A record of
	// another account is ignored, so the page shows what it shows without a record.
	const [joinedBefore] = useState(() => readJoined(workspaceSlug, arrival, accountId));
	// The page can stay open longer than the token lives, and then it holds no usable token. Every send reads the
	// token again.
	const [expired, setExpired] = useState(false);
	const tokenToSend = () => {
		const current = readJoinToken(workspaceSlug, arrival);
		if (current === undefined) {
			setExpired(true);
		}
		return current;
	};
	// Two activations can come before the page renders the pending button, so the state of the request is too late.
	const joining = useRef(false);
	// An attempt without an answer may have joined the person, so a later answer below 500 must not deny it.
	const [unconfirmed, setUnconfirmed] = useState(false);
	const forgetOnRefusal = (error: unknown) => {
		if (refuses(error)) {
			forgetJoinToken(workspaceSlug, arrival);
		}
	};

	// The preview is a POST so that the token stays out of the URL. It reads and changes nothing.
	const preview = useMutation({
		...previewTeamProjectJoinMutation(),
		retry: false,
		onError: forgetOnRefusal,
	});
	const join = useMutation({
		...joinTeamProjectMutation(),
		// Joins of one arrival run one after another: a reopened page cannot race a join that is still in flight.
		scope: { id: `team-project-join:${workspaceSlug}:${arrival ?? ""}` },
		// A join that waited in that queue runs after the join before it answered. This arrival joined then, so it sends
		// nothing: `onJoin` runs too early to see that, because the earlier join has not answered when the person acts.
		mutationFn: async (variables) => {
			const joinedAlready = readJoined(workspaceSlug, arrival, accountId);
			if (joinedAlready !== undefined) {
				return joinedAlready;
			}
			const { data } = await joinTeamProject({ ...variables, throwOnError: true });
			return data;
		},
		onSuccess: async (answer) => {
			rememberJoin(workspaceSlug, arrival, accountId, answer);
			await Promise.all([
				readWorkspacesAfterJoin(queryClient),
				invalidateWorkspaceReads(queryClient, answer.workspace.slug, READS_A_JOIN_CHANGES),
			]);
		},
		onError: (error) => {
			forgetOnRefusal(error);
			if (joinProblemOf(error, false).kind === "unconfirmed") {
				setUnconfirmed(true);
			}
		},
	});
	const { mutate: loadPreview } = preview;
	useEffect(() => {
		if (token === undefined) {
			return;
		}
		// The token captured at render can expire before this effect runs, so the send reads it again.
		const current = readJoinToken(workspaceSlug, arrival);
		if (current === undefined) {
			// oxlint-disable-next-line react/set-state-in-effect -- Only this read, after the render, can see that the token expired in between.
			setExpired(true);
			return;
		}
		loadPreview({ path: { workspaceSlug }, body: { token: current } });
	}, [arrival, loadPreview, token, workspaceSlug]);

	// The order is the claim that each state may make. A join record of this account says that the person joined.
	// Without a usable token in this tab, the link itself may still work, so the page asks for it again and says
	// nothing else. Only an answer of the server says that the link does not work.
	let state: TeamProjectJoinState;
	if (joinedBefore !== undefined) {
		state = { status: "joined", team: joinedBefore };
	} else if (token === undefined || expired) {
		state = { status: "reopen" };
	} else if (preview.isError && refuses(preview.error)) {
		state = { status: "refused" };
	} else if (join.isSuccess) {
		state = { status: "joined", team: join.data };
	} else if (join.isError && refuses(join.error)) {
		state = { status: "refused" };
	} else if (preview.isError) {
		state = {
			status: "error",
			message: problemDetailOf(preview.error, "We could not check this link. Try again."),
			onRetry: () => {
				const current = tokenToSend();
				if (current !== undefined) {
					loadPreview({ path: { workspaceSlug }, body: { token: current } });
				}
			},
		};
	} else if (preview.isSuccess) {
		state = {
			status: "preview",
			team: preview.data,
			pending: join.isPending,
			joinProblem: join.isError ? joinProblemOf(join.error, unconfirmed) : undefined,
			onJoin: () => {
				const current = joining.current ? undefined : tokenToSend();
				if (current === undefined) {
					return;
				}
				joining.current = true;
				join.mutate(
					{ path: { workspaceSlug }, body: { token: current } },
					{
						onSettled: () => {
							joining.current = false;
						},
					},
				);
			},
		};
	} else {
		state = { status: "loading" };
	}

	return <TeamProjectJoinPage state={state} />;
}
