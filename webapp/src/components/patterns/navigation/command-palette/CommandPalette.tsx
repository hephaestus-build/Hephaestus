import {
	ArrowRightLeft,
	BookUser,
	BrainCircuit,
	Building2,
	CircleDollarSign,
	Compass,
	FolderGit2,
	FlaskConical,
	Gauge,
	Handshake,
	Inbox,
	Keyboard,
	KeyRound,
	LibraryBig,
	ListChecks,
	type LucideIcon,
	MessageSquarePlus,
	MessageSquareText,
	Monitor,
	Milestone,
	Moon,
	Network,
	PanelLeft,
	PlugZapIcon,
	Plus,
	ScanEye,
	ScrollText,
	Settings2,
	ShieldCheck,
	ListRestart,
	SlidersHorizontal,
	Sun,
	UserRoundCog,
	Users,
	Workflow,
} from "lucide-react";
import { Fragment, type ReactNode, useRef, useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { GitHubIcon } from "@/components/icons/brand";
import { memberPageIcons } from "@/components/patterns/navigation/member-page-icons";
import {
	Command as CommandRoot,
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
	createCommandController,
} from "@/components/ui/command";
import { COMMAND_GROUPS, type Command } from "@/lib/commands/command-list";
import { shortcutAria, shortcutLabel } from "@/lib/keyboard-shortcuts";
import { andList } from "@/lib/text";

import {
	DATA_PAGE_GROUPS,
	type DataPage,
	type DataPageGroup,
	type PalettePage,
} from "./palette-pages";

/** The sidebar's icon for the same page, so that a page looks the same in both. */
const ICONS: Record<string, LucideIcon | typeof GitHubIcon> = {
	...memberPageIcons,
	"practice-reviews": Workflow,
	"practice-setup": ListChecks,
	"create-practice": Plus,
	"review-settings": ScanEye,
	members: BookUser,
	"team-setup": Network,
	"team-projects": Users,
	"mentoring-plans": Milestone,
	"member-onboarding": Handshake,
	integrations: PlugZapIcon,
	"workspace-ai-models": BrainCircuit,
	"workspace-ai-usage": CircleDollarSign,
	"workspace-audit-log": ScrollText,
	"workspace-settings": Settings2,
	"instance-administration": Gauge,
	"provider-resource-cleanup": ListRestart,
	users: Users,
	"person-data": ShieldCheck,
	"research-datasets": FlaskConical,
	"instance-workspaces": Building2,
	"github-installations": GitHubIcon,
	"login-providers": KeyRound,
	"practice-catalog": LibraryBig,
	reports: MessageSquareText,
	"instance-ai-models": BrainCircuit,
	"instance-ai-usage": CircleDollarSign,
	"instance-audit-log": ScrollText,
	"instance-failed-events": Inbox,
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

/** The icon of the page that lists the records of each heading. */
const DATA_PAGE_ICONS: Record<DataPageGroup, LucideIcon> = {
	Practices: Compass,
	"Practice settings": ListChecks,
	Repositories: FolderGit2,
	Members: BookUser,
};

function CommandIcon({ command }: { command: Command | DataPage }) {
	if (command.kind === "data-page") {
		const Icon = DATA_PAGE_ICONS[command.group];
		return <Icon aria-hidden />;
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
	/** Pages that the workspace's data names, such as practices. They list while the person types. */
	dataPages?: readonly DataPage[];
	/** The data pages are still loading: the list is busy, and says nothing matches only once they are in. */
	dataPagesLoading?: boolean;
	/** The headings whose pages did not load, which a search that finds nothing names. */
	dataPagesFailed?: readonly DataPageGroup[];
	/** Pages for the typed words themselves, such as the members page searched for them. */
	searchPages?: (query: string) => readonly DataPage[];
	/** The pages opened last from the palette, newest first. They list first while the search is empty. */
	recent?: readonly PalettePage[];
	/**
	 * Runs the chosen command or page once the palette has closed and focus is back where it was, so a
	 * command that moves focus, such as opening a form, keeps it.
	 */
	onRun: (command: Command | DataPage) => void;
	/** Open the conversation with the typed question. An empty string keeps the existing draft. */
	onAsk?: (query: string) => void;
	/** Offer to ask about the current page when the search is empty and onAsk is available. */
	canAskAboutPage?: boolean;
}

/**
 * Where a command put focus, such as the draft in the open conversation panel. UI SDK returns focus
 * after `onOpenChangeComplete` ran the command, so without this it takes focus back from the command.
 */
function focusMovedByCommand() {
	const active = document.activeElement;
	return active instanceof HTMLElement && active !== document.body ? active : undefined;
}

/** Find a page or an action by name, and go there or run it. */
export function CommandPalette({ open, onOpenChange, ...search }: CommandPaletteProps) {
	const chosen = useRef<(() => void) | undefined>(undefined);
	// Only a command that ran keeps the focus it moved. Escape returns focus where it was.
	const ran = useRef(false);
	return (
		<CommandDialog
			title="Search pages and actions"
			description="Use the arrow keys to choose a result. Press Enter to open it."
			open={open}
			onOpenChange={onOpenChange}
			finalFocus={() => (ran.current ? focusMovedByCommand() : undefined)}
			onOpenChangeComplete={(isOpen) => {
				const run = chosen.current;
				chosen.current = undefined;
				ran.current = false;
				if (!isOpen && run) {
					run();
					ran.current = true;
				}
			}}
		>
			<PaletteSearch
				{...search}
				onChoose={(run) => {
					chosen.current = run;
					onOpenChange(false);
				}}
			/>
		</CommandDialog>
	);
}

/** The value of the question row, which no command id can take. */
const ASK_VALUE = "ask-hephaestus:question";
const ASK_PAGE_VALUE = "ask-hephaestus:page";

/** The highlight moves only where the person moves it: a key, the pointer or a controller. */
const MOVED_BY_THE_PERSON: ReadonlySet<string> = new Set([
	"list-navigation",
	"item-hover",
	"imperative",
]);

/**
 * The row to highlight. While the person types, UI SDK highlights the first row that matches. A row
 * for the typed words matches every search and lists after the pages, so it is first only when no
 * page or practice matches: then the question to Hephaestus takes the highlight, and stays the last
 * row, so ArrowUp reaches the row above it, such as the members search.
 */
function preferAsk(next: string | null, reason: string, asks: boolean): string | null {
	return asks && next?.startsWith("search:") === true && !MOVED_BY_THE_PERSON.has(reason)
		? ASK_VALUE
		: next;
}

const NONE: readonly never[] = [];

/** What runs a row, by its value. */
type Runs = Map<string, () => void>;

/** Recent results appear without their original group headings. */
function recentScope(entry: Command | DataPage) {
	if (entry.kind === "data-page") {
		return entry.group === "Practices" ? PAGE_LABELS["practice-profile"] : entry.group;
	}
	if (entry.group === "Administration") {
		return "Workspace";
	}
	if (entry.group === "Instance administration") {
		return "Instance";
	}
	return null;
}

function PageItem({
	recent = false,
	value,
	entry,
	label,
	children,
}: {
	value: string;
	entry: Command | DataPage;
	recent?: boolean;
	/** The text the search matches, when it is not the entry's label. */
	label?: string;
	children?: ReactNode;
}) {
	const scope = recent ? recentScope(entry) : undefined;
	const shortcut = entry.kind === "data-page" ? undefined : entry.shortcut;
	return (
		<CommandItem
			className="@container/result"
			value={value}
			label={label ?? entry.label}
			keywords={[...entry.keywords]}
			aria-keyshortcuts={shortcut && shortcutAria(shortcut)}
		>
			<CommandItemIcon>
				<CommandIcon command={entry} />
			</CommandItemIcon>
			{scope ? (
				<span className="flex min-w-0 flex-1 flex-col @sm/result:flex-row @sm/result:items-center @sm/result:gap-2">
					<CommandItemText>{entry.label}</CommandItemText>
					<span className="shrink-0 text-xs text-muted-foreground">{scope}</span>
				</span>
			) : (
				(children ?? <CommandItemText>{entry.label}</CommandItemText>)
			)}
			{shortcut && <CommandShortcut aria-hidden>{shortcutLabel(shortcut)}</CommandShortcut>}
		</CommandItem>
	);
}

function AskItem({ query }: { query: string }) {
	const question = query.trim();
	return (
		<CommandItem
			value={question ? ASK_VALUE : ASK_PAGE_VALUE}
			label={question ? query : "Ask about this page"}
			data-agent-confirm="Opens your conversation with Hephaestus and marks its answers read."
		>
			<CommandItemIcon>
				<HephaestusMark size={16} />
			</CommandItemIcon>
			{question ? (
				<span className="min-w-0 flex-1 truncate">Ask Hephaestus: “{question}”</span>
			) : (
				<CommandItemText>Ask about this page</CommandItemText>
			)}
		</CommandItem>
	);
}

/** Mounted with each open, so every open starts with an empty search. */
function PaletteSearch({
	commands,
	dataPages = NONE,
	dataPagesLoading = false,
	dataPagesFailed = NONE,
	searchPages,
	recent = NONE,
	onRun,
	onAsk,
	canAskAboutPage = false,
	onChoose,
}: Omit<CommandPaletteProps, "open" | "onOpenChange"> & { onChoose: (run: () => void) => void }) {
	const [query, setQuery] = useState("");
	const [controller] = useState(createCommandController);
	const typed = query.trim();
	// Filled here, not by the rows: a row that the compiler keeps from the last render would add nothing.
	const runs: Runs = new Map();
	const runsAs = (value: string, entry: Command | DataPage) => {
		runs.set(value, () => onRun(entry));
		return value;
	};
	const sections: { heading?: string; items: ReactNode[] }[] = [];

	if (typed === "" && recent.length > 0) {
		sections.push({
			heading: "Recent",
			items: recent.map((entry) => (
				<PageItem recent key={entry.id} value={runsAs(`recent:${entry.id}`, entry)} entry={entry} />
			)),
		});
	}
	for (const group of COMMAND_GROUPS) {
		const items = commands
			.filter((command) => command.group === group)
			.map((command) => (
				<PageItem key={command.id} value={runsAs(command.id, command)} entry={command} />
			));
		if (group === "You" && typed === "" && canAskAboutPage && onAsk) {
			runs.set(ASK_PAGE_VALUE, () => onAsk(""));
			items.push(<AskItem key={ASK_PAGE_VALUE} query="" />);
		}
		if (items.length > 0) {
			sections.push({ heading: group, items });
		}
	}
	// Names from data list only for a search: unsearched, every practice and repository would bury the
	// pages and actions.
	//
	// A row for the typed words searches by those words, so it matches every search. It mounts again
	// with each change of them: the search picks the row to highlight before a changed label reaches
	// it, and only a mount makes it pick again, so Enter runs the row when it is the only one.
	if (typed !== "") {
		const typedPages = searchPages?.(query) ?? [];
		for (const group of DATA_PAGE_GROUPS) {
			const items = [
				...dataPages
					.filter((page) => page.group === group)
					.map((page) => <PageItem key={page.id} value={runsAs(page.id, page)} entry={page} />),
				...typedPages
					.filter((page) => page.group === group)
					.map((page) => (
						<PageItem
							key={`${page.id}:${query}`}
							value={runsAs(`search:${page.id}`, page)}
							entry={page}
							label={query}
						>
							<span className="min-w-0 flex-1 truncate">{page.label}</span>
						</PageItem>
					)),
			];
			if (items.length > 0) {
				sections.push({ heading: group, items });
			}
		}
		if (onAsk) {
			runs.set(ASK_VALUE, () => onAsk(typed));
			sections.push({ items: [<AskItem key={`${ASK_VALUE}:${query}`} query={query} />] });
		}
	}
	const unloaded = dataPagesFailed.map((group) => group.toLowerCase());
	const nothingMatches =
		unloaded.length === 0
			? "No results"
			: `We could not load ${andList.format(unloaded)}. Try again.`;

	return (
		<CommandRoot
			query={query}
			onQueryChange={setQuery}
			controller={controller}
			onValueChange={(next, details) => {
				if (preferAsk(next, details.reason, runs.has(ASK_VALUE)) !== next) {
					details.cancel();
					controller.setValue(ASK_VALUE);
				}
			}}
			status={dataPagesLoading ? "loading" : "idle"}
			onAction={(value) => {
				const run = runs.get(value);
				if (run) {
					onChoose(run);
				}
			}}
		>
			<CommandInput aria-label="Search pages and actions" placeholder="Search pages and actions…" />
			<CommandEmpty>
				{({ empty, loading }) => {
					if (!empty) {
						return null;
					}
					return loading ? "Searching…" : nothingMatches;
				}}
			</CommandEmpty>
			<CommandList>
				{sections.map(({ heading, items }, index) => (
					<Fragment key={heading ?? "ask"}>
						{index > 0 && <CommandSeparator />}
						{heading === undefined ? (
							items
						) : (
							<CommandGroup>
								<CommandGroupLabel>{heading}</CommandGroupLabel>
								{items}
							</CommandGroup>
						)}
					</Fragment>
				))}
			</CommandList>
		</CommandRoot>
	);
}
