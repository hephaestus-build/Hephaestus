import { useMutation, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useEffect, useState } from "react";

import {
	joinTeamProjectMutation,
	listWorkspacesOptions,
	previewTeamProjectJoinMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	TeamProjectJoinPage,
	type TeamProjectJoinState,
} from "@/components/team-projects/TeamProjectJoinPage";
import { pageTitle } from "@/lib/page-title";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";

import { forgetJoinToken, readJoinToken } from "@/routes/-team-project-join-token";

/** A malformed token and a link that leads nowhere get the same answer. */
const refuses = (error: unknown) => {
	const status = problemStatusOf(error);
	return status === 400 || status === 404;
};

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
	// Read once per arrival: forgetting the token after the join must not change what this arrival shows.
	const [token] = useState(() => readJoinToken(workspaceSlug, arrival));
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
		onSuccess: async () => {
			forgetJoinToken(workspaceSlug, arrival);
			// The person may be a workspace member only now. The workspace gate reads this list, so read it fresh
			// before the page links to the workspace: nothing observes it here, and an invalidation alone would
			// leave the old list for the gate, which sends a non-member to another workspace.
			// The join itself succeeded, so a list that cannot be read must not turn it into a failure.
			await queryClient
				.query({ ...listWorkspacesOptions(), staleTime: 0, retry: false })
				.catch(() => undefined);
		},
		onError: forgetOnRefusal,
	});
	const { mutate: loadPreview } = preview;
	useEffect(() => {
		if (token !== undefined) {
			loadPreview({ path: { workspaceSlug }, body: { token } });
		}
	}, [loadPreview, token, workspaceSlug]);

	let state: TeamProjectJoinState;
	if (token === undefined || (preview.isError && refuses(preview.error))) {
		state = { status: "refused" };
	} else if (join.isSuccess) {
		state = { status: "joined", team: join.data };
	} else if (join.isError && refuses(join.error)) {
		state = { status: "refused" };
	} else if (preview.isError) {
		state = {
			status: "error",
			message: problemDetailOf(preview.error, "The link could not be checked."),
			onRetry: () => {
				loadPreview({ path: { workspaceSlug }, body: { token } });
			},
		};
	} else if (preview.isSuccess) {
		state = {
			status: "preview",
			team: preview.data,
			pending: join.isPending,
			joinError: join.isError
				? problemDetailOf(join.error, "Something went wrong. Try again.")
				: undefined,
			onJoin: () => {
				join.mutate({ path: { workspaceSlug }, body: { token } });
			},
		};
	} else {
		state = { status: "loading" };
	}

	return <TeamProjectJoinPage state={state} />;
}
