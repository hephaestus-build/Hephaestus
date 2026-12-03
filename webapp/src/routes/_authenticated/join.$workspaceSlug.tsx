import { useMutation, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useLocation } from "@tanstack/react-router";
import { useEffect } from "react";

import {
	joinTeamProjectMutation,
	listWorkspacesQueryKey,
	previewTeamProjectJoinMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	TeamProjectJoinPage,
	type TeamProjectJoinState,
} from "@/components/team-projects/TeamProjectJoinPage";
import { pageTitle } from "@/lib/page-title";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";

/** The secret part of a team project join link, as the server issues it. */
const TOKEN = /^[A-Za-z0-9_-]{43}$/u;

/** A malformed token and a link that leads nowhere get the same answer. */
const refuses = (error: unknown) => {
	const status = problemStatusOf(error);
	return status === 400 || status === 404;
};

/**
 * A team project join link opens `/join/<workspaceSlug>#<token>`. The token stays in the fragment, so
 * the browser never sends it in a request line. The page sits outside the workspace layout because
 * that layout sends a person who is not a member of the workspace away.
 */
export const Route = createFileRoute("/_authenticated/join/$workspaceSlug")({
	staticData: { surface: "auth" },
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
	const hash = useLocation({ select: (location) => location.hash });
	const token = TOKEN.test(hash) ? hash : undefined;
	// A new link on the same path changes only the fragment, so the page would stay mounted with the
	// last link's preview and join. The key starts each link fresh.
	return (
		<TeamProjectJoinFlow
			key={`${workspaceSlug}#${token ?? ""}`}
			workspaceSlug={workspaceSlug}
			token={token}
		/>
	);
}

function TeamProjectJoinFlow({
	workspaceSlug,
	token,
}: {
	workspaceSlug: string;
	token: string | undefined;
}) {
	const queryClient = useQueryClient();

	// The preview is a POST so that the token stays out of the URL. It reads and changes nothing.
	const preview = useMutation({ ...previewTeamProjectJoinMutation(), retry: false });
	const join = useMutation({
		...joinTeamProjectMutation(),
		onSuccess: async () => {
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		},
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
		state = { status: "joined", team: join.data, workspaceSlug };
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
