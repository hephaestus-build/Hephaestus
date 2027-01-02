import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import type { StepUpChallenge } from "@/lib/problem-detail";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { UsersContainer } from "@/modules/accounts/signin/UsersContainer";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/admin/users")({
	head: organizationAdminHead(PAGE_LABELS.users),
	validateSearch: z.object({ q: z.string().max(200).optional().catch(undefined) }),
	component: AdminUsersRoute,
});

function AdminUsersRoute() {
	const navigate = useNavigate({ from: Route.fullPath });
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	return (
		<>
			<UsersContainer
				search={Route.useSearch().q ?? ""}
				onSearchChange={(search) => {
					void navigate({
						search: { q: search || undefined },
						replace: true,
						resetScroll: false,
					});
				}}
				onSignInNeeded={setChallenge}
			/>
			<RecentSignInContainer challenge={challenge} onClose={() => setChallenge(undefined)} />
		</>
	);
}
