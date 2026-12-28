import {
	Link,
	defaultParseSearch,
	useCanGoBack,
	useLocation,
	useRouter,
} from "@tanstack/react-router";
import { ArrowLeft } from "lucide-react";

import type { ReactElement } from "react";

import { InlineLink } from "@/components/ui/inline-link";
import { safeReturnTo } from "@/runtime/auth/return-to";

interface BackParent {
	path: string;
	name: string;
}

export const HOME_BACK_PARENT = { path: "/", name: "Home" };

export function workspaceSettingsBackParent(workspaceSlug: string): BackParent {
	return {
		path: `/w/${encodeURIComponent(workspaceSlug)}/admin/settings`,
		name: "Workspace settings",
	};
}

export function workspaceIntegrationsBackParent(workspaceSlug: string): BackParent {
	return {
		path: `/w/${encodeURIComponent(workspaceSlug)}/admin/integrations`,
		name: "Integrations",
	};
}

interface PageBackProps {
	parent: BackParent;
	alternateParent?: BackParent;
}

/** Return through app history. A direct visit falls back to one of this page's named parents. */
export function PageBack({ parent, alternateParent }: PageBackProps) {
	const router = useRouter();
	const canGoBack = useCanGoBack();
	const returnTo = useLocation({ select: ({ search }) => search.returnTo });
	if (canGoBack) {
		return <PageBackLink onClick={() => router.history.back()}>Back</PageBackLink>;
	}
	const target =
		typeof returnTo === "string"
			? new URL(safeReturnTo(returnTo), "https://return.invalid")
			: undefined;
	// Only a named parent can restore filters or an anchor on a direct visit.
	const destination =
		alternateParent && target?.pathname === alternateParent.path ? alternateParent : parent;
	const saved = target?.pathname === destination.path ? target : undefined;
	return (
		<PageBackLink
			render={
				<Link
					to={destination.path}
					search={saved ? defaultParseSearch(saved.search) : undefined}
					hash={saved?.hash.slice(1)}
					replace
				/>
			}
		>
			{`Back to ${destination.name}`}
		</PageBackLink>
	);
}

type PageBackLinkProps = { children: string } & (
	| { render: ReactElement; onClick?: never }
	| { onClick: () => void; render?: never }
);

/** Pass a router link to preserve its destination and the browser's link actions. */
export function PageBackLink({ children, ...action }: PageBackLinkProps) {
	return (
		<InlineLink tone="action" size="sm" className="min-h-8 max-w-full self-start" {...action}>
			<ArrowLeft aria-hidden className="size-4 shrink-0 rtl:rotate-180" />
			<span className="min-w-0 wrap-anywhere">{children}</span>
		</InlineLink>
	);
}
