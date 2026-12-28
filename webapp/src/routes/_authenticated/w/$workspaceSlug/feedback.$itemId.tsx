import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

// Links posted on the work use this address.
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/feedback/$itemId")({
	validateSearch: z.object({ feedback: z.guid().optional().catch(undefined) }),
	beforeLoad: ({ params, search }) => {
		throw redirect({ to: "/w/$workspaceSlug/work/$itemId", params, search, replace: true });
	},
});
