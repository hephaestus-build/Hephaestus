import { cn } from "cn";
import { PlusIcon } from "lucide-react";
import { Bookmark, Canvas, Document, Message, Pin } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import s from "@/integrations/slack/foundations/Colors.module.css";
import v from "@/integrations/slack/items/thread/conversation.module.css";

const tabs = { Messages: Message, "Files & links": Document, Bookmarks: Bookmark, Pins: Pin };
export type ExtraTab = Exclude<keyof typeof tabs, "Messages"> | { canvas: string };
export function ChannelTabs({ extra }: { extra?: readonly ExtraTab[] }) {
	return (
		<div className={cn(s.root, v.tabs)}>
			<span>
				<Message size={icon.meta} />
				Messages
			</span>
			{extra?.map((item, index) => {
				const Glyph = typeof item === "string" ? tabs[item] : Canvas;
				return (
					<span key={index}>
						<Glyph size={icon.meta} />
						{typeof item === "string" ? item : item.canvas}
					</span>
				);
			})}
			<PlusIcon size={icon.standard} aria-hidden />
		</div>
	);
}
