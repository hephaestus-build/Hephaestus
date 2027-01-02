import { useQuery } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useEffect, useEffectEvent } from "react";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { openablePages } from "@/app/browser-tools/openable-pages";
import { commandList } from "@/app/shell/commands/command-list";
import { useConversationInNavigation } from "@/app/shell/use-conversation-in-navigation";
import { aiChoiceAllowsBrowserAssistant } from "@/lib/page-tools/browser-grant";
import type { PageToOpen } from "@/lib/page-tools/browser-tools";
import { loadBrowserTools } from "@/lib/page-tools/load-browser-tools";
import { aiChoiceOptions } from "@/modules/organizations/membership/member-setup-cache";
import { hasMinimumWorkspaceRole } from "@/modules/organizations/workspaces/shared/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * Registers the page tools for the assistant built into this browser (ADR 0170 decision 7). The gate
 * that renders it has checked the flag, the grant and WebMCP; this reads the AI choice. `open_page`
 * lists the pages that the command list offers this person in the workspace that the app shows.
 */
export function BrowserPageTools() {
	const navigate = useNavigate();
	const { isAppAdmin } = useAuth();
	const access = useWorkspaceAccess();
	const showConversation = useConversationInNavigation();
	const aiChoice = useQuery(aiChoiceOptions());

	const commands = commandList({
		workspaces: access.workspaces,
		activeWorkspace: access.chromeWorkspace,
		isAdmin: access.isAdmin,
		isOwner: hasMinimumWorkspaceRole(access.role, "OWNER"),
		isAppAdmin,
		showConversation,
	});
	const workspaceSlug = access.chromeWorkspaceSlug;
	const pages = openablePages(commands, workspaceSlug);

	if (!aiChoiceAllowsBrowserAssistant(aiChoice.data?.choice)) {
		return null;
	}
	// A switch of the workspace, or a list that changed with the role, registers the tools again.
	// Ids and labels are fixed strings of the command list.
	const registration = [workspaceSlug ?? "", ...pages.map(({ id, label }) => `${id}:${label}`)];
	return (
		<Registration
			key={registration.join("\n")}
			pages={pages}
			openPage={(id) => {
				// The link of the command as it is now: the AI choice returns to the current page.
				const command = commands.find((each) => each.kind === "page" && each.id === id);
				if (command?.kind !== "page" || !pages.some((page) => page.id === id)) {
					return false;
				}
				void navigate(command.link);
				return true;
			}}
		/>
	);
}

/** Registers once, for the list it mounted with, and unregisters when it unmounts. */
function Registration({
	pages,
	openPage,
}: {
	pages: readonly PageToOpen[];
	openPage: (id: string) => boolean;
}) {
	const mountedPages = useEffectEvent(() => pages);
	const open = useEffectEvent((id: string) => openPage(id));
	useEffect(() => {
		const controller = new AbortController();
		void loadBrowserTools({
			pages: mountedPages(),
			openPage: (id) => open(id),
			signal: controller.signal,
		});
		return () => controller.abort();
	}, []);
	return null;
}
