import { Link } from "@tanstack/react-router";
import { LockIcon } from "lucide-react";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { buttonVariants } from "@/components/ui/button";
import type { Structure, StructureMembership } from "@/integrations/people/structure";
import { structureView } from "@/integrations/people/structure-tree";
import { settingsLink } from "@/lib/commands/settings-pages";

export function membershipDetails(structure: Structure, member: StructureMembership) {
	const columns = structureView(structure)?.columns ?? [];
	return columns.map((column) => {
		const value = column.text(member, structure);
		return (
			value !== undefined && (
				<span className="text-sm text-muted-foreground" key={column.title}>
					{column.detail?.(value) ?? value}
				</span>
			)
		);
	});
}

/**
 * The reader is no workspace admin, and no connected account of theirs is in the team or group. The
 * server gives the members only to those two, for every tool.
 */
export function MembersNotVisible({ structure }: { structure: Structure }) {
	const kind = structureView(structure)?.name.toLowerCase() ?? "membership";
	return (
		<EmptyState
			variant="plain"
			icon={<LockIcon aria-hidden />}
			title="You cannot see the members"
			description={`Only the members of this ${kind} and workspace admins can see who is in it. If you are a member, connect your ${structure.tool.name} account.`}
			action={
				<Link
					{...settingsLink("account", "connected-accounts")}
					className={buttonVariants({ variant: "outline", size: "sm" })}
				>
					Connect an account
				</Link>
			}
		/>
	);
}
