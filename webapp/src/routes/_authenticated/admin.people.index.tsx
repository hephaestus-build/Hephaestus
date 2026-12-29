import { createFileRoute, Link, useLocation } from "@tanstack/react-router";
import { accountSearch } from "@/areas/accounts/admin/users/account-search";
import { AdminAccounts } from "@/areas/accounts/admin/users/AdminAccounts";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { focusOnArrival } from "@/lib/focus-on-arrival";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { instanceAdminHead } from "@/lib/page-title";
import { useAdminAccounts } from "./-use-admin-accounts";

export const Route = createFileRoute("/_authenticated/admin/people/")({
	head: instanceAdminHead(PAGE_LABELS.users),
	validateSearch: accountSearch,
	component: People,
});

function People() {
	const { q, group } = Route.useSearch();
	const { accounts } = useAdminAccounts({ q, group });
	const returning = useLocation({ select: (location) => location.hash === "manage" });
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS.users} />
			<AdminAccounts
				{...accounts}
				manage={
					<ManageButton
						render={
							<Link
								id="manage"
								ref={returning ? focusOnArrival : undefined}
								to="/admin/people/manage"
								search={{ q, group }}
								resetScroll={false}
							/>
						}
					/>
				}
			/>
		</PageLayout>
	);
}
