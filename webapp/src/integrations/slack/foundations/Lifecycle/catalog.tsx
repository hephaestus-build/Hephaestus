import type { ProviderCatalogGroup } from "@/stories/integrations/ProviderCatalog";
import { board } from "./board";
import { notes, type PartName } from "./notes";
import d from "./guide.module.css";

const pieces = new Map(board.pieces.map((piece) => [piece.id, piece]));
const pages = new Map<string, string>([
	["Reactions", "Reaction"],
	["Replies", "Thread"],
	["RichList", "List"],
	["MessageEvidence", "Citation"],
	["MessagePreview", "Preview"],
	["Views", "Filters"],
	["Profile", "Person"],
	["MessageRow", "Row"],
	["ReactionDetail", "Reaction"],
	["HuddleRow", "Huddle"],
	["DesktopSplit", "SplitView"],
	["ChannelTabs", "Tabs"],
	["Wordmark", "Brand"],
	["ChannelName", "Channel"],
	["ThreadHeader", "Thread"],
]);
function part(key: PartName) {
	const { id, name, group, component, hint } = notes[key];
	const piece = pieces.get(id);
	if (!piece) {
		throw new Error(`Missing Slack example ${id}`);
	}
	return {
		id,
		name,
		section: group,
		page: pages.get(key) ?? key,
		hint,
		sample: (
			<div className={d.preview} data-part={group}>
				{piece.render("native")}
			</div>
		),
		wide:
			piece.wide === true ||
			group === "compositions" ||
			key === "ChannelHeader" ||
			key === "Composer",
		exports: [component],
	};
}
export const groups = [
	{
		name: "Channel and thread",
		hint: "Follow the same report across both panes and the Activity feed.",
		parts: [
			part("DesktopSplit"),
			part("SplitView"),
			part("MessageRow"),
			part("Thread"),
			part("ActivityFeed"),
		],
	},
	{
		name: "Identity and places",
		hint: "Check the workspace, people, roles and channel access.",
		parts: [
			part("Mark"),
			part("Wordmark"),
			part("Avatar"),
			part("AvatarStack"),
			part("Badge"),
			part("Name"),
			part("Presence"),
			part("ChannelName"),
			part("Counter"),
			part("External"),
			part("Profile"),
			part("Channel"),
			part("ChannelHeader"),
			part("ChannelTabs"),
			part("MentionMatches"),
			part("ChannelPicker"),
		],
	},
	{
		name: "Message parts",
		hint: "Inspect the smallest pieces of a conversation.",
		parts: [
			part("State"),
			part("Timestamp"),
			part("Divider"),
			part("Mention"),
			part("Emoji"),
			part("Reaction"),
			part("Code"),
			part("Quote"),
			part("Link"),
			part("Modifier"),
			part("Message"),
			part("MessageActions"),
			part("Reactions"),
			part("ReactionDetail"),
			part("Replies"),
			part("ThreadHeader"),
			part("Composer"),
			part("SystemEvent"),
		],
	},
	{
		name: "Activity and shared work",
		hint: "Look for the details that explain what changed.",
		parts: [
			part("Activity"),
			part("ActivityViews"),
			part("HuddleRow"),
			part("Huddle"),
			part("Invitation"),
			part("File"),
			part("ToDo"),
			part("List"),
		],
	},
	{
		name: "Block Kit",
		hint: "Build a read-only picture of an app message or form.",
		parts: [
			part("Button"),
			part("InputBlock"),
			part("Option"),
			part("Progress"),
			part("Section"),
			part("Context"),
			part("Alert"),
			part("Table"),
			part("RichList"),
			part("Plan"),
		],
	},
	{
		name: "Workspace views",
		hint: "See how Slack groups messages, huddles and app activity.",
		parts: [
			part("Workspace"),
			part("Mobile"),
			part("Conversation"),
			part("Views"),
			part("Huddles"),
			part("SearchResults"),
			part("Canvas"),
			part("RouteReport"),
			part("ReportModal"),
			part("AppHome"),
			part("DirectMessage"),
			part("Drafts"),
			part("Notification"),
		],
	},
	{
		name: "Evidence and previews",
		hint: "Show only the facts a person can see.",
		parts: [part("MessageEvidence"), part("MessagePreview")],
	},
] satisfies readonly ProviderCatalogGroup[];
