import { Link, linkOptions } from "@tanstack/react-router";
import { createContext, use, type ComponentProps, type ReactElement } from "react";
import { useDetailLink } from "./DetailBoundary";

export const WorkWorkspace = createContext<string | undefined>(undefined);

interface WorkLinkProps extends Omit<ComponentProps<"a">, "href"> {
	workspaceSlug?: string;
	itemId: string;
	hash?: string;
}

/**
 * How a page that opens work over itself links to it, such as a level of its own stack. Without
 * one, a link to work goes to the page of the work.
 */
export const WorkLinkTarget = createContext<
	((link: Omit<WorkLinkProps, "workspaceSlug">) => ReactElement) | undefined
>(undefined);

export function WorkLink({ workspaceSlug, itemId, hash, ...props }: WorkLinkProps) {
	const current = use(WorkWorkspace);
	const slug = workspaceSlug ?? current;
	const detailLink = useDetailLink();
	const target = use(WorkLinkTarget);
	if (slug === undefined) {
		return <span>{props.children}</span>;
	}
	// A page opens only the work of its own workspace over itself.
	if (target !== undefined && slug === current) {
		return target({ itemId, hash, ...props });
	}
	return (
		<Link
			{...props}
			{...detailLink(
				linkOptions({
					to: "/w/$workspaceSlug/work/items/$itemId",
					params: { workspaceSlug: slug, itemId },
					hash,
				}),
			)}
		/>
	);
}
