import { Badge } from "@/integrations/outline/components/Badge";
import { Button } from "@/integrations/outline/components/Button";
import { KeyboardShortcut } from "@/integrations/outline/components/KeyboardShortcut";
import { iconSize } from "@/integrations/outline/foundations/tokens";

import type { Glyph } from "@/domain/integrations/contract/define-integration";
import type { Person } from "@/integrations/outline/components/Avatar";
import { AvatarStack } from "@/integrations/outline/components/AvatarStack";
import { type Page, PageIcon } from "@/integrations/outline/examples/CollectionTree";
import {
	Pin,
	Subscribe,
	Unsubscribe,
	Unstarred,
	Starred,
	CaretDown,
	Done,
	Export,
	Restore,
	Trash,
	Move,
	Duplicate,
	History,
	NewDocument,
	Archive,
	Bold,
	Italic,
	Strikethrough,
	Highlight,
	Code,
	Comment,
	Link,
	Heading1,
	Heading2,
	BlockQuote,
	Table,
	TodoList,
	More,
	Edit,
	Globe,
	TableOfContents,
	Search,
	Input,
	Checkmark,
	Disconnected,
} from "@/integrations/outline/foundations/glyphs";
import { notices } from "./EditorBlocks";
import styles from "@/integrations/outline/foundations/Colors.module.css";

// These are still views of the editor. They do not issue commands to an Outline instance.
export function PageTools({
	mode,
	editors,
	publicLink = false,
}: {
	mode: "draft" | "new" | "read" | "editing" | "mobile";
	editors?: readonly Person[];
	publicLink?: boolean;
}) {
	return (
		<div className={styles.tools}>
			<TableOfContents />
			{editors && <AvatarStack people={editors} />}
			{(mode === "draft" || mode === "new") && (
				<>
					<span className={styles.saveLabel}>
						<Button tone="neutral" label="Save draft" />
					</span>
					<span className={styles.mobileSave} role="img" aria-label="Save draft">
						<Done />
					</span>
					<Button label={mode === "draft" ? "Publish" : "Publish…"} />
				</>
			)}
			{mode === "editing" && (
				<>
					<span className={styles.saveLabel}>
						<Button label="Done editing" />
					</span>
					<span className={styles.mobileSave} role="img" aria-label="Done editing">
						<Done />
					</span>
				</>
			)}
			{(mode === "read" || mode === "mobile") && (
				<>
					{mode === "read" && (
						<span className={styles.neutral}>
							{publicLink && <Globe size={iconSize.action} />}Share
						</span>
					)}
					<span className={styles.neutral}>
						<Edit size={iconSize.action} />
						{mode === "read" && "Edit"}
					</span>
				</>
			)}
			<More />
		</div>
	);
}

interface Command {
	icon: Glyph;
	label: string;
	keys?: string;
	divider?: boolean;
	submenu?: boolean;
}
const insert = [
	{ icon: Heading1, label: "Big heading", keys: "⌃ ⇧ 1" },
	{ icon: Heading2, label: "Medium heading", keys: "⌃ ⇧ 2" },
	{ icon: TodoList, label: "Todo list", keys: "⌃ ⇧ 7" },
	{ icon: Table, label: "Table" },
	{ icon: BlockQuote, label: "Quote", keys: "⌘ ]" },
	{ icon: Code, label: "Code block", keys: "⌃ ⇧ C" },
] satisfies Command[];

export function CommandMenu({
	title,
	commands = insert,
	selected,
}: {
	title: string;
	commands?: readonly Command[];
	selected: string;
}) {
	return (
		<div className={styles.menu}>
			<strong>{title}</strong>
			{commands.map(({ icon: Icon, label, keys, divider, submenu }) => (
				<div key={label} data-divider={divider} data-active={label === selected}>
					<Icon />
					<span>{label}</span>
					{submenu === true && <CaretDown className={styles.forward} size={iconSize.metadata} />}
					{keys !== undefined && <KeyboardShortcut keys={keys} />}
				</div>
			))}
		</div>
	);
}

export function NoticeMenu() {
	return (
		<CommandMenu title="Insert" commands={Object.values(notices)} selected={notices.tip.label} />
	);
}

export function DocumentCommands({
	starred,
	subscribed,
}: {
	starred: boolean;
	subscribed: boolean;
}) {
	const commands = [
		starred ? { label: "Unstar", icon: Unstarred } : { label: "Star", icon: Starred },
		subscribed
			? { label: "Unsubscribe", icon: Unsubscribe }
			: { label: "Subscribe", icon: Subscribe },
		{ label: "Pin", icon: Pin },
		{ label: "Nested document", icon: NewDocument },
		{ label: "History", icon: History },
		{ label: "Move", icon: Move },
		{ label: "Duplicate…", icon: Duplicate },
		{ label: "Archive…", icon: Archive },
		{ label: "Delete…", icon: Trash },
	] satisfies Command[];
	return <CommandMenu title="Document options" commands={commands} selected="History" />;
}

export function RevisionCommands({ licensed = false }: { licensed?: boolean }) {
	const additional = licensed
		? [
				{ label: "Rename", icon: Edit },
				{ label: "Delete", icon: Trash, divider: true },
			]
		: [];
	return (
		<CommandMenu
			title="Revision options"
			selected="Restore"
			commands={[
				{ label: "Restore", icon: Restore },
				{ label: "Copy link", icon: Link, divider: true },
				{ label: "Export", icon: Export, submenu: true },
				...additional,
			]}
		/>
	);
}

export function Formatting({ template = false }: { template?: boolean }) {
	return (
		<span
			className={styles.toolbar}
			role="img"
			aria-label={
				template ? "Template formatting with Placeholder" : "Text formatting with Comment"
			}
		>
			<Heading1 />
			<Heading2 />
			<BlockQuote />
			<i />
			{template && <Input className={styles.link} />}
			<Bold />
			<Italic />
			<Strikethrough />
			<Highlight />
			<Code />
			<i />
			<Link />
			{!template && <Comment />}
		</span>
	);
}

export function TemplatePicker({ pages, selected }: { pages: readonly Page[]; selected: Page }) {
	return (
		<div className={styles.menu}>
			<strong>Templates</strong>
			{pages.map((page) => (
				<div data-active={selected.title === page.title} key={page.title}>
					<PageIcon page={page} />
					{page.title}
				</div>
			))}
		</div>
	);
}

export function FindDocument({
	query,
	results,
}: {
	query: string;
	results: readonly (Page & { place: string; context?: string; archived?: boolean })[];
}) {
	return (
		<div className={styles.search}>
			<div className={styles.query}>
				<Search />
				<span className={styles.queryText}>{query}</span>
			</div>
			{results.length > 0
				? results.map((item, index) => (
						<div className={styles.hit} key={item.place + item.title} data-active={index === 0}>
							<PageIcon page={item} />
							<div>
								<bdi>{item.title}</bdi> {item.archived === true && <Badge>Archived</Badge>}
								{item.context !== undefined && (
									<p className={styles.resultContext} dir="auto">
										{item.context}
									</p>
								)}
								<span className={styles.meta}>{item.place}</span>
							</div>
						</div>
					))
				: null}
			{query.trim() === "" ? (
				results.length === 0 && <div className={styles.muted}>No results</div>
			) : (
				<div className={styles.hit} data-active={results.length === 0}>
					<Search />
					<span>
						Search documents for “<bdi>{query}</bdi>”
					</span>
				</div>
			)}
		</div>
	);
}

export function Toast({ text }: { text: string }) {
	return (
		<span className={styles.toast}>
			<Checkmark size={iconSize.action} />
			{text}
		</span>
	);
}

export function Offline() {
	return (
		<div className={styles.deprecation}>
			<Disconnected />
			<div>
				<strong>Server connection lost</strong>
				<p>Edits you make will sync once you’re online</p>
			</div>
		</div>
	);
}
