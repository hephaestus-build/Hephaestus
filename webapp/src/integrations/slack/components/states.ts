import { cn } from "cn";
import { CircleCheckIcon, CircleHelpIcon, MessageSquareOffIcon, Trash2Icon } from "lucide-react";
import type { NativeState } from "@/integrations/define-integration";
import {
	Broadcast,
	Channel,
	ChannelArchive,
	Connect,
	Huddle,
	Message,
	Private,
	Schedule,
	Thread,
	Write,
} from "@/integrations/slack/foundations/glyphs";
import s from "./State.module.css";

const muted = cn(s.muted);
const accent = cn(s.accent);
export const messageState = {
	sent: { label: "Sent", icon: Message, ink: muted },
	edited: { label: "edited", icon: Write, ink: muted },
	deleted: { label: "This message was deleted.", icon: Trash2Icon, ink: muted },
	unavailable: { label: "Message unavailable", icon: MessageSquareOffIcon, ink: muted },
	draft: { label: "Draft", icon: Write, ink: muted },
	scheduled: { label: "Scheduled", icon: Schedule, ink: accent },
	thread: { label: "Thread", icon: Thread, ink: accent },
	broadcast: { label: "Also sent to", icon: Broadcast, ink: accent },
	unknown: { label: "Unknown message state", icon: CircleHelpIcon, ink: muted },
} satisfies Record<string, NativeState>;
export const channelState = {
	public: { label: "Public channel", icon: Channel, ink: cn(s.text) },
	private: { label: "Private channel", icon: Private, ink: cn(s.text) },
	shared: { label: "Slack Connect", icon: Connect, ink: cn(s.text) },
	archived: { label: "Archived", icon: ChannelArchive, ink: muted },
} satisfies Record<string, NativeState>;
export const huddleState = {
	live: { label: "Huddle in progress", icon: Huddle, ink: cn(s.green) },
	ended: { label: "Huddle ended", icon: CircleCheckIcon, ink: muted },
} satisfies Record<string, NativeState>;
