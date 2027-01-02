import { createFileRoute, notFound, redirect } from "@tanstack/react-router";
import { WORK_ITEM_ID } from "@/modules/context/entities/items/work-item-id";

// Feedback already posted on a provider links here by workspace item ID.
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/feedback/$itemId")({
	beforeLoad: ({ params }) => {
		if (!WORK_ITEM_ID.test(params.itemId)) {
			throw notFound();
		}
		throw redirect({
			to: "/w/$workspaceSlug/work/items/$itemId",
			params,
			hash: "feedback",
			replace: true,
		});
	},
});
