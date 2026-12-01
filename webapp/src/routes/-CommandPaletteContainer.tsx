import { CommandPalette } from "@/components/command-palette/CommandPalette";
import { useCommands } from "@/hooks/use-commands";

interface CommandPaletteContainerProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Opens the feedback composer, which the header owns. */
	onSendFeedback: () => void;
	/** Opens the keyboard shortcuts sheet. */
	onShowKeyboardShortcuts: () => void;
}

/** The palette with the commands of the signed-in person. */
export default function CommandPaletteContainer({
	open,
	onOpenChange,
	onSendFeedback,
	onShowKeyboardShortcuts,
}: CommandPaletteContainerProps) {
	const { commands, run } = useCommands({ onSendFeedback, onShowKeyboardShortcuts });
	return <CommandPalette open={open} onOpenChange={onOpenChange} commands={commands} onRun={run} />;
}
