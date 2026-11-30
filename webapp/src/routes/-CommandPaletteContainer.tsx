import { useLocation, useNavigate } from "@tanstack/react-router";

import { CommandPalette } from "@/components/command-palette/CommandPalette";
import { useSidebar } from "@/components/ui/sidebar";
import { useConversationInNavigation } from "@/hooks/use-conversation-in-navigation";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { useWorkspaceSwitcher } from "@/hooks/use-workspace-switcher";
import { type Command, commandList } from "@/lib/commands/command-list";
import { useAuth } from "@/runtime/auth/AuthContext";
import { useTheme } from "@/runtime/theme/ThemeContext";

interface CommandPaletteContainerProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Opens the feedback composer, which the header owns. */
	onSendFeedback: () => void;
}

/**
 * The palette with the commands of the signed-in person. It reads the same roles and the same
 * workspace as the sidebar, so it never offers a page that the sidebar hides.
 */
export default function CommandPaletteContainer({
	open,
	onOpenChange,
	onSendFeedback,
}: CommandPaletteContainerProps) {
	const navigate = useNavigate();
	const { href } = useLocation();
	const { isAppAdmin } = useAuth();
	const access = useWorkspaceAccess();
	const showConversation = useConversationInNavigation();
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

	return <CommandPalette open={open} onOpenChange={onOpenChange} commands={commands} onRun={run} />;
}
