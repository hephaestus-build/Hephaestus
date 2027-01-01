import { useNavigate } from "@tanstack/react-router";

import { useSidebar } from "@/components/ui/sidebar";
import { useConversationInNavigation } from "@/app/shell/use-conversation-in-navigation";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { useWorkspaceSwitcher } from "@/app/shell/use-workspace-switcher";
import { type Command, commandList } from "@/app/shell/commands/command-list";
import { hasMinimumWorkspaceRole } from "@/domain/workspaces/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";
import { useTheme } from "@/runtime/theme/ThemeContext";

interface UseCommandsOptions {
	/** Opens the feedback composer, which the shell owns. */
	onSendFeedback: () => void;
	/** Opens the keyboard shortcuts sheet. */
	onShowKeyboardShortcuts: () => void;
}

/**
 * The commands of the signed-in person, and what runs one. It reads the same roles and the same
 * workspace as the sidebar, so the palette and the shortcuts never offer a page that the sidebar hides.
 */
export function useCommands({ onSendFeedback, onShowKeyboardShortcuts }: UseCommandsOptions) {
	const navigate = useNavigate();
	const { isAppAdmin, hasRole } = useAuth();
	const access = useWorkspaceAccess();
	const showConversation = useConversationInNavigation();
	const switchWorkspace = useWorkspaceSwitcher();
	const { toggleSidebar } = useSidebar();
	const { setTheme } = useTheme();

	const commands = commandList({
		workspaces: access.workspaces,
		activeWorkspace: access.chromeWorkspace,
		isAdmin: access.isAdmin,
		isOwner: hasMinimumWorkspaceRole(access.role, "OWNER"),
		isAppAdmin,
		isOrganizationAdmin: hasRole("organization_admin"),
		showConversation,
	});

	const run = (command: Command) => {
		if (command.kind === "page") {
			void navigate(command.link);
			return;
		}
		const { action } = command;
		switch (action.type) {
			case "toggle-sidebar": {
				toggleSidebar();
				break;
			}
			case "send-product-feedback": {
				onSendFeedback();
				break;
			}
			case "show-keyboard-shortcuts": {
				onShowKeyboardShortcuts();
				break;
			}
			case "open-address": {
				window.open(action.url, "_blank", "noopener,noreferrer");
				break;
			}
			case "set-theme": {
				setTheme(action.theme);
				break;
			}
			case "switch-workspace": {
				void switchWorkspace(action.workspace);
				break;
			}
		}
	};

	return { commands, run };
}
