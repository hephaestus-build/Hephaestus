import { createFileRoute, notFound, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/$page")({
	beforeLoad: async ({ context, params: { workspaceSlug, page } }) => {
		// A route's options are in the entry, so the tools' settings load only for a former address.
		const { isFormerPage, onlyConnectionOf } = await import("./-former-page");
		if (!isFormerPage(page)) {
			throw notFound();
		}
		const only = await onlyConnectionOf(context.queryClient, workspaceSlug, page);
		throw redirect({
			to: "/w/$workspaceSlug/admin/integrations",
			params: { workspaceSlug },
			search: only === undefined ? {} : { detail: [`connection:${only}`] },
			replace: true,
		});
	},
});
