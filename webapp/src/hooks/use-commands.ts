import { useLocation, useNavigate } from "@tanstack/react-router";

import { useSidebar } from "@/components/ui/sidebar";
import {
	useConversationInNavigation,
	usePersonalConversationInNavigation,
} from "@/hooks/use-conversation-in-navigation";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { useWorkspaceSwitcher } from "@/hooks/use-workspace-switcher";
import { type Command, commandList } from "@/lib/commands/command-list";
import { useAuth } from "@/runtime/auth/AuthContext";
import { useTheme } from "@/runtime/theme/ThemeContext";

interface UseCommandsOptions {
	/** Opens the feedback composer, which the header owns. */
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
	const { href } = useLocation();
	const { isAppAdmin } = useAuth();
	const access = useWorkspaceAccess();
	const showConversation = useConversationInNavigation();
	const showPersonalConversation = usePersonalConversationInNavigation().offered;
	const switchWorkspace = useWorkspaceSwitcher();
	const { toggleSidebar } = useSidebar();
	const { setTheme } = useTheme();

	const commands = commandList({
		workspaces: access.workspaces,
		activeWorkspace: access.chromeWorkspace,
		isAdmin: access.isAdmin,
		isOwner: access.role === "OWNER",
		isAppAdmin,
		showConversation,
		showPersonalConversation,
		returnTo: href,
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
