import { useCanGoBack, useLocation, useRouter } from "@tanstack/react-router";
import { ArrowLeft } from "lucide-react";

import { cn } from "cn";

import { Button } from "@/components/ui/button";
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

interface PageBackProps {
	parent: BackParent;
	alternateParent?: BackParent;
	className?: string;
}

export function PageBack({ parent, alternateParent, className }: PageBackProps) {
	const router = useRouter();
	const canGoBack = useCanGoBack();
	const returnTo = useLocation({ select: ({ search }) => search.returnTo });
	const target =
		typeof returnTo === "string"
			? new URL(safeReturnTo(returnTo), "https://return.invalid")
			: undefined;
	// Only the named parents can supply a cold-load destination, including for workspace pages.
	const destination =
		alternateParent && target?.pathname === alternateParent.path ? alternateParent : parent;
	const back = () => {
		if (canGoBack) {
			router.history.back();
			return;
		}
		const href =
			target?.pathname === destination.path
				? `${destination.path}${target.search}${target.hash}`
				: destination.path;
		void router.navigate({ href, replace: true });
	};

	return (
		<Button
			variant="quiet"
			className={cn(
				"-ms-2.5 h-auto min-h-9 max-w-full self-start text-start whitespace-normal",
				className,
			)}
			onClick={back}
		>
			<ArrowLeft aria-hidden="true" data-icon="inline-start" />
			<span className="min-w-0 wrap-anywhere">
				{canGoBack ? "Back" : `Back to ${destination.name}`}
			</span>
		</Button>
	);
}
