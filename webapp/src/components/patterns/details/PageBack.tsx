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
	/** What the address of the parent says beside its path. */
	search?: Record<string, string>;
	name: string;
}

export const HOME_BACK_PARENT = { path: "/", name: "Home" };

export function workspaceIntegrationsBackParent(workspaceSlug: string): BackParent {
	return {
		path: `/w/${encodeURIComponent(workspaceSlug)}/admin/integrations`,
		name: "Integrations",
	};
}

interface PageBackProps {
	parent: BackParent;
}

/**
 * The way back above the title of a detail page.
 *
 * **Use it** on a page that a list or another page opened. It returns through the history of the app, so filters and scroll come back.
 * **Not for** a destination in the sidebar or the account menu: such a page has no Back. Not for a drawer level: its header has the path. For a destination that stays the same whatever the history, use `PageBackLink` with a router link.
 *
 * A direct visit has no history. The link then names `parent` and goes there. A `returnTo` address that
 * points at that parent restores its filters.
 */
export function PageBack({ parent }: PageBackProps) {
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
	// Only the named parent can restore filters or an anchor on a direct visit.
	const saved = target?.pathname === parent.path ? target : undefined;
	return (
		<PageBackLink
			render={
				<Link
					to={parent.path}
					search={saved ? defaultParseSearch(saved.search) : parent.search}
					hash={saved?.hash.slice(1)}
					replace
				/>
			}
		>
			{`Back to ${parent.name}`}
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
