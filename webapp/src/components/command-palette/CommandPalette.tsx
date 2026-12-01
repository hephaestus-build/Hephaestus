import {
	Activity,
	ArrowRightLeft,
	BookUser,
	BrainCircuit,
	Building2,
	ChartNoAxesGantt,
	CircleDollarSign,
	Compass,
	FileSearch,
	FlaskConical,
	Gauge,
	Handshake,
	Keyboard,
	KeyRound,
	LibraryBig,
	LifeBuoy,
	ListChecks,
	type LucideIcon,
	MessageSquarePlus,
	MessageSquareText,
	Monitor,
	Moon,
	Network,
	PanelLeft,
	PlugZapIcon,
	ScanEye,
	ScrollText,
	Settings2,
	ShieldCheck,
	SlidersHorizontal,
	Sun,
	UserRoundCog,
	Users,
	Workflow,
} from "lucide-react";
import { Fragment, useRef } from "react";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { GitHubIcon } from "@/components/icons/brand";
import {
	CommandDialog,
	CommandEmpty,
	CommandGroup,
	CommandGroupLabel,
	CommandInput,
	CommandItem,
	CommandItemIcon,
	CommandItemText,
	CommandList,
	CommandSeparator,
	CommandShortcut,
	Command as CommandRoot,
} from "@/components/ui/command";
import { COMMAND_GROUPS, type Command } from "@/lib/commands/command-list";
import { shortcutAria, shortcutLabel } from "@/lib/keyboard-shortcuts";

/** The sidebar's icon for the same page, so that a page looks the same in both. */
const ICONS: Record<string, LucideIcon | typeof GitHubIcon> = {
	"practice-profile": Compass,
	activity: Activity,
	"practices-across-the-workspace": ChartNoAxesGantt,
	"workspace-activity": Building2,
	teams: Users,
	"practice-reviews": Workflow,
	"practice-setup": ListChecks,
	"review-settings": ScanEye,
	scans: FileSearch,
	members: BookUser,
	"team-setup": Network,
	"member-onboarding": Handshake,
	integrations: PlugZapIcon,
	"workspace-ai-models": BrainCircuit,
	"workspace-ai-usage": CircleDollarSign,
	"workspace-audit-log": ScrollText,
	"workspace-settings": Settings2,
	"instance-administration": Gauge,
	"provider-removals": ShieldCheck,
	users: Users,
	"person-data": ShieldCheck,
	"support-shares": LifeBuoy,
	"research-datasets": FlaskConical,
	"instance-workspaces": Building2,
	"github-installations": GitHubIcon,
	"login-providers": KeyRound,
	"practice-catalog": LibraryBig,
	reports: MessageSquareText,
	"instance-ai-models": BrainCircuit,
	"instance-ai-usage": CircleDollarSign,
	"instance-audit-log": ScrollText,
	"instance-settings": Settings2,
	"ai-choice": SlidersHorizontal,
	"user-settings": UserRoundCog,
	"toggle-sidebar": PanelLeft,
	"send-product-feedback": MessageSquarePlus,
	"keyboard-shortcuts": Keyboard,
	"theme-light": Sun,
	"theme-dark": Moon,
	"theme-system": Monitor,
};

function CommandIcon({ command }: { command: Command }) {
	if (command.id === "ask-hephaestus") {
		return <HephaestusMark size={16} />;
	}
	const Icon =
		ICONS[command.id] ??
		(command.kind === "action" && command.action.type === "switch-workspace"
			? ArrowRightLeft
			: undefined);
	return Icon ? <Icon aria-hidden /> : null;
}

export interface CommandPaletteProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** In the order to list them; each group lists under its heading. */
	commands: readonly Command[];
	/**
	 * Runs the chosen command once the palette has closed and focus is back where it was, so a
	 * command that moves focus, such as opening a form, keeps it.
	 */
	onRun: (command: Command) => void;
}

/** Find a page or an action by name, and go there or run it. */
export function CommandPalette({ open, onOpenChange, commands, onRun }: CommandPaletteProps) {
	const chosen = useRef<Command | undefined>(undefined);
	const groups = COMMAND_GROUPS.map((group) => ({
		group,
		commands: commands.filter((command) => command.group === group),
	})).filter((entry) => entry.commands.length > 0);

	return (
		<CommandDialog
			title="Search pages and actions"
			description="Type to filter. Enter goes to the highlighted page or runs the highlighted action."
			open={open}
			onOpenChange={onOpenChange}
			onOpenChangeComplete={(isOpen) => {
				const command = chosen.current;
				chosen.current = undefined;
				if (!isOpen && command) {
					onRun(command);
				}
			}}
		>
			<CommandRoot
				onAction={(id) => {
					chosen.current = commands.find((command) => command.id === id);
					onOpenChange(false);
				}}
			>
				<CommandInput
					aria-label="Search pages and actions"
					placeholder="Go to a page or run an action…"
				/>
				<CommandEmpty>No commands match</CommandEmpty>
				<CommandList>
					{groups.map(({ group, commands: grouped }, index) => (
						<Fragment key={group}>
							{index > 0 && <CommandSeparator />}
							<CommandGroup>
								<CommandGroupLabel>{group}</CommandGroupLabel>
								{grouped.map((command) => (
									<CommandItem
										key={command.id}
										value={command.id}
										label={command.label}
										keywords={[...command.keywords]}
										aria-keyshortcuts={command.shortcut && shortcutAria(command.shortcut)}
									>
										<CommandItemIcon>
											<CommandIcon command={command} />
										</CommandItemIcon>
										<CommandItemText>{command.label}</CommandItemText>
										{command.shortcut && (
											<CommandShortcut aria-hidden>
												{shortcutLabel(command.shortcut)}
											</CommandShortcut>
										)}
									</CommandItem>
								))}
							</CommandGroup>
						</Fragment>
					))}
				</CommandList>
			</CommandRoot>
		</CommandDialog>
	);
}
