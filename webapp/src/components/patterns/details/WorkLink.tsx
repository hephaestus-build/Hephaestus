import { Link, linkOptions } from "@tanstack/react-router";
import { createContext, use, type ComponentProps } from "react";
import { useDetailLink } from "./DetailBoundary";

export const WorkWorkspace = createContext<string | undefined>(undefined);

interface WorkLinkProps extends Omit<ComponentProps<"a">, "href"> {
	workspaceSlug?: string;
	itemId: string;
	hash?: string;
}

export function WorkLink({ workspaceSlug, itemId, hash, ...props }: WorkLinkProps) {
	const current = use(WorkWorkspace);
	const slug = workspaceSlug ?? current;
	const detailLink = useDetailLink();
	if (slug === undefined) {
		return <span>{props.children}</span>;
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
