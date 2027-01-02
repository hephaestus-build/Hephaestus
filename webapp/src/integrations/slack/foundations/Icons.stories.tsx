import { cn } from "cn";
import * as ui from "lucide-react";
import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Field, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import { Mark } from "@/integrations/slack/components/Mark";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import { formatNumber } from "@/lib/numbers";
import * as glyph from "./glyphs";
import { icon } from "./metrics";
import s from "./Colors.module.css";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

type SymbolSpec = readonly [
	Glyph,
	string,
	string,
	string,
	"blue" | "green" | "meta" | "ink" | "red",
];
const drawings = [
	[Mark, "Slack", "The workspace provider", sources.brand, "ink"],
	[glyph.Channel, "Channel", "Public channel", sources.channel, "ink"],
	[glyph.Private, "Private", "Private channel", sources.channel, "ink"],
	[
		glyph.Connect,
		"Slack Connect",
		"A shared channel with an external organization",
		sources.connect,
		"ink",
	],
	[glyph.Message, "Message", "Read or reply", sources.schedule, "ink"],
	[glyph.Thread, "Thread", "Replies to one message", sources.thread, "blue"],
	[glyph.Canvas, "Canvas", "A shared page", sources.canvas, "ink"],
	[glyph.List, "List", "Work items in rows", sources.lists, "ink"],
	[glyph.Huddle, "Huddle", "A live conversation", sources.huddle, "green"],
	[glyph.Reaction, "Add reaction", "Add an emoji", sources.reaction, "ink"],
	[glyph.Send, "Send", "Post a message", sources.schedule, "green"],
	[glyph.Broadcast, "Broadcast", "Share a reply with the channel", sources.broadcast, "blue"],
	[glyph.Sound, "Audio", "Voice clip or speaking participant", sources.clips, "green"],
	[glyph.Todo, "To-do", "Track a saved message", sources.saved, "ink"],
	[glyph.Later, "Saved", "Save a message", sources.saved, "ink"],
	[glyph.Pin, "Pin", "Find a pinned message", sources.tabs, "ink"],
	[glyph.Write, "Write", "Draft or edit a message", sources.edit, "ink"],
	[glyph.Schedule, "Schedule", "Choose a send time", sources.schedule, "blue"],
	[glyph.Workflow, "Workflow", "Run a workflow", sources.workflow, "ink"],
	[glyph.MentionIcon, "Mention", "A person or group", sources.mention, "blue"],
	[glyph.Forward, "Forward", "Share a message in another place", sources.forward, "ink"],
	[glyph.Assistant, "Ask Slackbot", "Ask about a message", sources.activity, "ink"],
	[glyph.More, "More actions", "Show other actions", sources.display, "ink"],
	[glyph.Direct, "Direct message", "A conversation with a person", sources.direct, "ink"],
	[glyph.Read, "Unreads", "Filter unread activity", sources.activity, "ink"],
	[glyph.Filters, "Filters", "Narrow the feed", sources.activity, "ink"],
	[glyph.Detailed, "View as detailed", "Activity with context", sources.activity, "ink"],
	[glyph.Dense, "View as dense", "Compact activity", sources.activity, "ink"],
	[glyph.Bookmark, "Bookmarks", "Open saved channel links", sources.tabs, "ink"],
	[glyph.Up, "Send reply", "Send a reply to the thread", sources.thread, "ink"],
	[glyph.Document, "File", "Shared file", sources.file, "ink"],
	[glyph.Group, "People", "Group members", sources.group, "ink"],
	[glyph.Meeting, "Date", "Choose a date", sources.picker, "ink"],
	[glyph.Linked, "Link", "Reference to another place", sources.link, "blue"],
	[glyph.Signal, "Audio levels", "Speaking in a huddle", sources.huddle, "green"],
	[glyph.Shortcut, "Shortcut", "Open a shortcut", sources.workflow, "ink"],
	[glyph.ChannelArchive, "Archive", "Archived channel", sources.archive, "ink"],
] satisfies readonly SymbolSpec[];
const supporting = [
	[
		ui.ArchiveRestoreIcon,
		"Archive Restore",
		"Unarchive channel",
		"https://lucide.dev/icons/",
		"meta",
	],
	[ui.ArrowDownIcon, "Arrow Down", "Jump to new messages", "https://lucide.dev/icons/", "meta"],
	[ui.AtSignIcon, "At Sign", "Mention a person", "https://lucide.dev/icons/", "meta"],
	[ui.BatteryFullIcon, "Battery Full", "Battery charge", "https://lucide.dev/icons/", "meta"],
	[ui.BellIcon, "Bell", "Notifications", "https://lucide.dev/icons/", "meta"],
	[ui.BellOffIcon, "Bell Off", "Paused notifications", "https://lucide.dev/icons/", "meta"],
	[ui.BracesIcon, "Braces", "Code snippet", "https://lucide.dev/icons/", "meta"],
	[ui.CheckIcon, "Check", "Checked", "https://lucide.dev/icons/", "meta"],
	[ui.ChevronDownIcon, "Chevron Down", "Expand", "https://lucide.dev/icons/", "meta"],
	[ui.ChevronLeftIcon, "Chevron Left", "Back", "https://lucide.dev/icons/", "meta"],
	[ui.ChevronRightIcon, "Chevron Right", "Next", "https://lucide.dev/icons/", "meta"],
	[ui.CircleAlertIcon, "Circle Alert", "Task failed", "https://lucide.dev/icons/", "meta"],
	[ui.CircleCheckIcon, "Circle Check", "Completed", "https://lucide.dev/icons/", "meta"],
	[ui.CircleHelpIcon, "Circle Help", "Unrecognized state", "https://lucide.dev/icons/", "meta"],
	[ui.CircleIcon, "Circle", "Available or away", "https://lucide.dev/icons/", "meta"],
	[ui.CircleXIcon, "Circle X", "Failed", "https://lucide.dev/icons/", "meta"],
	[ui.ClockIcon, "Clock", "Local time", "https://lucide.dev/icons/", "meta"],
	[ui.EllipsisIcon, "Ellipsis", "More options", "https://lucide.dev/icons/", "meta"],
	[ui.FileIcon, "File", "File", "https://lucide.dev/icons/", "meta"],
	[ui.HistoryIcon, "History", "Version history", "https://lucide.dev/icons/", "meta"],
	[ui.HomeIcon, "Home", "Workspace home", "https://lucide.dev/icons/", "meta"],
	[ui.InfoIcon, "Info", "Information", "https://lucide.dev/icons/", "meta"],
	[ui.LinkIcon, "Link", "Web link", "https://lucide.dev/icons/", "meta"],
	[ui.LoaderCircleIcon, "Loader Circle", "Loading", "https://lucide.dev/icons/", "meta"],
	[ui.MessageCircleIcon, "Message Circle", "Canvas comment", "https://lucide.dev/icons/", "meta"],
	[
		ui.MessageSquareLockIcon,
		"Message Square Lock",
		"Private message",
		"https://lucide.dev/icons/",
		"meta",
	],
	[ui.MicIcon, "Mic", "Microphone on", "https://lucide.dev/icons/", "meta"],
	[ui.MicOffIcon, "Mic Off", "Microphone muted", "https://lucide.dev/icons/", "meta"],
	[ui.MinusIcon, "Minus", "Mixed selection", "https://lucide.dev/icons/", "meta"],
	[ui.MonitorUpIcon, "Monitor Up", "Screen sharing", "https://lucide.dev/icons/", "meta"],
	[ui.PlusIcon, "Plus", "Add", "https://lucide.dev/icons/", "meta"],
	[ui.SearchIcon, "Search", "Search", "https://lucide.dev/icons/", "meta"],
	[ui.SignalIcon, "Signal", "Signal strength", "https://lucide.dev/icons/", "meta"],
	[ui.SmileIcon, "Smile", "Choose emoji", "https://lucide.dev/icons/", "meta"],
	[ui.SparklesIcon, "Sparkles", "Suggestions", "https://lucide.dev/icons/", "meta"],
	[ui.SquareIcon, "Square", "Unchecked", "https://lucide.dev/icons/", "meta"],
	[ui.StarIcon, "Star", "Star a channel", "https://lucide.dev/icons/", "meta"],
	[ui.TriangleAlertIcon, "Triangle Alert", "Warning", "https://lucide.dev/icons/", "meta"],
	[ui.UserMinusIcon, "User Minus", "Left the channel", "https://lucide.dev/icons/", "meta"],
	[ui.UserPlusIcon, "User Plus", "Joined the channel", "https://lucide.dev/icons/", "meta"],
	[ui.UsersIcon, "Users", "Members", "https://lucide.dev/icons/", "meta"],
	[ui.VideoIcon, "Video", "Video clip", "https://lucide.dev/icons/", "meta"],
	[ui.WifiIcon, "Wifi", "Wireless connection", "https://lucide.dev/icons/", "meta"],
	[ui.XIcon, "X", "Close", "https://lucide.dev/icons/", "meta"],
	[ui.Trash2Icon, "Trash2", "Deleted message", "https://lucide.dev/icons/", "meta"],
	[ui.MessageSquareOffIcon, "Message Square Off", "No access", "https://lucide.dev/icons/", "meta"],
] satisfies readonly SymbolSpec[];
function Sheet({ title, symbols }: { title: string; symbols: readonly SymbolSpec[] }) {
	if (symbols.length === 0) {
		return null;
	}
	return (
		<section className={d.section}>
			<h2>{title}</h2>
			<ul className={d.grid}>
				{symbols.map(([Glyph, name, hint, url, tone]) => (
					<li key={name} className={d.item}>
						<div className={d.pair}>
							{["light", "dark"].map((theme) => (
								<div key={theme} className={theme}>
									<div className={cn(s.surface, d.symbols)} data-tone={tone} aria-hidden>
										<Glyph size={icon.small} />
										<Glyph size={icon.standard} />
										<Glyph size={icon.large} />
									</div>
								</div>
							))}
						</div>
						<div className={d.text}>
							<InlineLink href={url} external tone="prose">
								{name}
							</InlineLink>
							<p>{hint}</p>
						</div>
					</li>
				))}
			</ul>
		</section>
	);
}
function Icons() {
	const [query, setQuery] = useState("");
	const match = ([, name, hint, , tone]: SymbolSpec) =>
		`${name} ${hint} ${tone}`.toLowerCase().includes(query.trim().toLowerCase());
	const primary = drawings.filter(match);
	const secondary = supporting.filter(match);
	const count = primary.length + secondary.length;
	return (
		<main className={d.page}>
			<p>
				Each pair shows 12, 16 and 24 px. The Slack mark uses the official paths. The other Slack
				drawings follow its public examples.
			</p>
			<div className={d.bar}>
				<Field>
					<FieldLabel>Find an icon</FieldLabel>
					<Input
						type="search"
						value={query}
						onValueChange={setQuery}
						placeholder="Channel, reply, green…"
					/>
				</Field>
				<span role="status">
					{formatNumber(count)} {count === 1 ? "icon" : "icons"}
				</span>
			</div>
			{count === 0 && <p>No icons match this search.</p>}
			<Sheet title="Slack" symbols={primary} />
			<Sheet title="Supporting icons from Lucide" symbols={secondary} />
		</main>
	);
}
const meta = preview.meta({
	component: Icons,

	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"Use the Slack mark for the provider. The hash identifies public channels, the lock identifies private channels and linked shapes indicate Slack Connect.",
			},
		},
	},
});
export const Catalogue = meta.story();
export const Search = meta.story({
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("searchbox", { name: "Find an icon" });
		await userEvent.type(field, "shared channel");
		await expect(canvas.getByRole("link", { name: /Slack Connect/u })).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /More actions/u })).toBeNull();
		await userEvent.clear(field);
		await userEvent.type(field, "nonexistent-icon");
		await expect(canvas.getByText("No icons match this search.")).toBeVisible();
		await userEvent.clear(field);
		await expect(canvas.getByRole("link", { name: /More actions/u })).toBeVisible();
	},
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
