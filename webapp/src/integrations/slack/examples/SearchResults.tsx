import { cn } from "cn";
import { ChevronDownIcon, SearchIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Modifier, type QueryFilter } from "@/integrations/slack/components/Modifier";
import {
	Canvas,
	Channel,
	Document,
	Filters,
	Group,
	Message,
} from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import type { ChannelInfo } from "@/integrations/slack/items/thread/Channel";
import { ChannelName } from "@/integrations/slack/items/thread/ChannelName";
import { SlackMessage, type PostedMessage } from "@/integrations/slack/items/thread/Message";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

const categories = [
	{ type: "Messages", icon: Message },
	{ type: "Files", icon: Document },
	{ type: "People", icon: Group },
	{ type: "Channels", icon: Channel },
	{ type: "Canvases", icon: Canvas },
] as const;
export interface Result {
	channel: ChannelInfo;
	message: PostedMessage;
	day: string;
}
export function SearchResults({
	query,
	filters,
	results,
	register = "native",
}: {
	query: string;
	filters: readonly QueryFilter[];
	results: readonly Result[];
	register?: Register;
}) {
	return (
		<div className={cn(s.root, s.surface, v.panel, v.search)} data-register={register}>
			<div className={cn(s.row, v.query)}>
				<SearchIcon size={icon.standard} aria-hidden />
				{query}
				{filters.map((filter, i) => (
					<Modifier key={i} filter={filter} />
				))}
			</div>
			<div className={v.results}>
				<div className={v.categories}>
					{categories.map(({ type, icon: Icon }) => (
						<span key={type} data-active={type === "Messages"}>
							<Icon size={icon.standard} />
							{type === "Messages" && <span className="sr-only">Selected </span>}
							{type}
						</span>
					))}
				</div>
				<div className={cn(v.tabs, v.mobile)}>
					<span data-active="true">
						<span className="sr-only">Selected </span>Messages
					</span>
					<span>Canvases</span>
					<span>Files</span>
					<span>Channels</span>
					<span>People</span>
					<span>Workflows</span>
				</div>
				<div className={s.stack}>
					<div className={cn(s.row, v.controls)}>
						<span className={cn(s.line, v.mobile)}>
							Sort <ChevronDownIcon size={icon.meta} aria-hidden />
						</span>
						<span className={s.line}>
							<Filters size={icon.standard} />
							Filters
						</span>
					</div>
					{results.length === 0 && <div className={s.meta}>No results</div>}
					{results.map((result, index) => (
						<div key={index} className={v.hit}>
							<div className={s.row}>
								<ChannelName register={register} channel={result.channel} />
								<small>{result.day}</small>
							</div>
							<SlackMessage message={result.message} register={register} />
						</div>
					))}
				</div>
			</div>
		</div>
	);
}
