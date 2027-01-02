import {
	ArrowRightLeft,
	BookOpen,
	BookUser,
	CircleDollarSign,
	FolderGit2,
	Handshake,
	Info,
	Keyboard,
	KeyRound,
	ListChecks,
	ListRestart,
	type LucideIcon,
	Megaphone,
	Monitor,
	Moon,
	PanelLeft,
	PersonStanding,
	Plus,
	Scale,
	ScanEye,
	ScrollText,
	Sun,
} from "lucide-react";
import { Fragment, type ReactNode, useRef, useState } from "react";

import { COMMAND_GROUPS, type Command } from "@/app/shell/commands/command-list";
import { shortcutAria, shortcutLabel } from "@/app/shell/keyboard-shortcuts";
import { pageIcons } from "@/app/shell/page-icons";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import {
	LearningIcon,
	MentoringIcon,
	PracticeIcon,
	PrivacyIcon,
	ReviewIcon,
} from "@/components/icons/concept-icons";
import type { Glyph } from "@/components/patterns/status/status-def";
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
import { andList } from "@/lib/text";

import {
	DATA_PAGE_GROUPS,
	type DataPage,
	type DataPageGroup,
	type PalettePage,
} from "./palette-pages";

/** The sidebar's icon for the same page, so that a page looks the same in both. */
const ICONS: Record<string, LucideIcon | Glyph> = {
	...pageIcons,
	"practice-setup": ListChecks,
	"create-practice": Plus,
	"learning-outcomes-setup": LearningIcon,
	"learning-activities-setup": LearningIcon,
	"learning-resources-setup": LearningIcon,
	"learning-catalog": LearningIcon,
	"learning-releases": LearningIcon,
	members: BookUser,
	"all-reviews": ReviewIcon,
	"review-checks": ReviewIcon,
	"review-problems": ReviewIcon,
	"review-settings": ScanEye,
	programs: MentoringIcon,
	"workspace-ai-usage": CircleDollarSign,
	"member-onboarding": Handshake,
	"workspace-audit-log": ScrollText,
	"person-data": PrivacyIcon,
	"instance-ai-usage": CircleDollarSign,
	"organization-ai-budget": CircleDollarSign,
	"login-providers": KeyRound,
	"instance-audit-log": ScrollText,
	"provider-resource-cleanup": ListRestart,
	"toggle-sidebar": PanelLeft,
	"keyboard-shortcuts": Keyboard,
	"user-guide": BookOpen,
	"admin-guide": BookOpen,
	"whats-new": Megaphone,
	accessibility: PersonStanding,
	privacy: PrivacyIcon,
	imprint: Scale,
	about: Info,
	"theme-light": Sun,
	"theme-dark": Moon,
	"theme-system": Monitor,
};

/** The icon of the page that lists the records of each heading. */
const DATA_PAGE_ICONS: Partial<Record<DataPageGroup, LucideIcon>> = {
	Practices: PracticeIcon,
	Repositories: FolderGit2,
	Projects: FolderGit2,
	"Practice settings": ListChecks,
	Members: BookUser,
};

function CommandIcon({ command }: { command: Command | DataPage }) {
	if (command.kind === "data-page") {
		if (command.mark != null) {
			return command.mark;
		}
		const Icon = DATA_PAGE_ICONS[command.group];
		return Icon ? <Icon aria-hidden /> : null;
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

/**
 * Search: find a page or an action by name, and go there or run it.
 *
 * **Use it** once, in the app shell. A new page or action joins it through its command, not through a second search.
 * **Not for** a search of one list: use `SearchInput` above that list. Not for a choice in a form: use `Select`.
 *
 * It opens on Cmd+K on a Mac or Ctrl+K elsewhere, and from the search button. Typing filters by name and
 * by other words, such as "people" for Members. The arrow keys move the highlight, Enter runs the row
 * after the palette has closed, and Escape first clears the search and then closes. It lists only what
 * the person's role can open. Where Hephaestus can answer, the typed words can become a draft question.
 * While names load, the list is busy. A failed source is named.
 */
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
		return entry.group;
	}
	if (entry.group === "Admin") {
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
			data-agent-confirm={entry.kind === "action" ? undefined : entry.loadWrites}
		>
			<CommandItemIcon>
				<CommandIcon command={entry} />
			</CommandItemIcon>
			{scope == null ? (
				(children ?? <CommandItemText>{entry.label}</CommandItemText>)
			) : (
				<span className="flex min-w-0 flex-1 flex-col @sm/result:flex-row @sm/result:items-center @sm/result:gap-2">
					<CommandItemText>{entry.label}</CommandItemText>
					<span className="truncate text-xs text-muted-foreground">{scope}</span>
				</span>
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
			label={question ? query : "Ask from this page"}
			data-agent-confirm="Opens your conversation with Hephaestus and marks its answers read."
		>
			<CommandItemIcon>
				<HephaestusMark size={16} />
			</CommandItemIcon>
			{question ? (
				<span className="min-w-0 flex-1 truncate">Ask Hephaestus: “{question}”</span>
			) : (
				<CommandItemText>Ask from this page</CommandItemText>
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
		if (group === "Workspace" && typed === "" && canAskAboutPage && onAsk) {
			runs.set(ASK_PAGE_VALUE, () => onAsk(""));
			items.push(<AskItem key={ASK_PAGE_VALUE} query="" />);
		}
		if (items.length > 0) {
			sections.push({ heading: group, items });
		}
	}
	// Names from data list only for a search: unsearched, every practice would bury the
	// pages and actions.
	//
	// A row for the typed words searches by those words, so it matches every search. It mounts again
	// with each change of them: the search picks the row to highlight before a changed label reaches
	// it, and only a mount makes it pick again, so Enter runs the row when it is the only one.
	if (typed !== "") {
		const typedPages = searchPages?.(query) ?? [];
		for (const group of DATA_PAGE_GROUPS) {
			const items: ReactNode[] = dataPages
				.filter((page) => page.group === group)
				.map((page) => <PageItem key={page.id} value={runsAs(page.id, page)} entry={page} />);
			for (const page of typedPages) {
				if (page.group !== group) {
					continue;
				}
				items.push(
					<PageItem
						key={`${page.id}:${query}`}
						value={runsAs(`search:${page.id}`, page)}
						entry={page}
						label={query}
					>
						<span className="min-w-0 flex-1 truncate">{page.label}</span>
					</PageItem>,
				);
			}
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
			: `Hephaestus could not load ${andList.format(unloaded)}. Try again.`;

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
