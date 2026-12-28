import { createFileRoute, redirect } from "@tanstack/react-router";

import { listAdminPracticePagesOptions } from "@/api/@tanstack/react-query.gen";
import { practiceSetupSearchSchema } from "@/areas/practices/admin/practices/practice-search";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { PRACTICE_SETUP_LEVEL_KINDS } from "@/components/practice-vocabulary/practice-setup-address";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/")({
	validateSearch: practiceSetupSearchSchema,
	beforeLoad: async ({ context, params, search }) => {
		const entry = parseDetailStack(search.detail, PRACTICE_SETUP_LEVEL_KINDS).at(-1);
		if (
			entry?.kind === "practice-new" ||
			entry?.kind === "catalog-practice" ||
			entry?.kind === "catalog-group" ||
			search.library === true
		) {
			throw redirect({ to: "/w/$workspaceSlug/practices/new", params, replace: true });
		}
		if (entry?.kind === "practice" || entry?.kind === "practice-edit") {
			const practices = await context.queryClient
				.query({
					...listAdminPracticePagesOptions({ path: params, ...inlinePasskey }),
					retry: false,
				})
				.catch(() => undefined);
			const practice = practices?.find(({ slug }) => slug === entry.id);
			if (practice) {
				throw redirect({
					to: "/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}",
					params: { ...params, practiceId: practice.id },
					search: { editGuide: entry.kind === "practice-edit" || undefined },
					replace: true,
				});
			}
		}
		throw redirect({
			to: "/w/$workspaceSlug/practices",
			params,
			search: { view: "workspace", practiceKind: search.focus },
			replace: true,
		});
	},
});
