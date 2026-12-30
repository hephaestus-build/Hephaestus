import { cn } from "cn";
import type { VisibleReference, WorkDiscussion } from "@/api/types.gen";
import { useNow } from "@/hooks/use-now";
import { Avatar } from "@/integrations/slack/components/Avatar";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { portrait } from "@/integrations/slack/foundations/metrics";
import { formatNumber } from "@/lib/numbers";
import type { ChannelInfo } from "./Channel";
import { ChannelName } from "./ChannelName";
import type { Person } from "./Person";
import { threadFacts } from "./thread-facts";
import s from "@/integrations/slack/foundations/Colors.module.css";

function Face({ person }: { person: Person }) {
	return (
		<span className={s.row}>
			<Avatar person={person} size={portrait.inline} />
			<bdi className="wrap-anywhere">{person.name}</bdi>
		</span>
	);
}

/** What Slack shows beside a thread: its channel, who started it, and who replied. */
export function ThreadFacts({
	discussion,
	actors,
	channel,
}: {
	discussion: WorkDiscussion;
	actors?: readonly VisibleReference[];
	channel?: ChannelInfo;
}) {
	const now = useNow();
	const {
		started,
		replies,
		lastReply,
		people,
		unknownPeople = 0,
	} = threadFacts(discussion, actors);
	if (!channel && !started && replies === undefined) {
		return null;
	}
	return (
		<dl
			data-agent-hidden
			aria-label="Thread details"
			data-register="compact"
			className={cn(s.root, "grid min-w-0 gap-3 [&_dd]:mt-1 [&_dt]:text-xs [&_dt]:text-(--meta)")}
		>
			{channel && (
				<div>
					<dt>Channel</dt>
					<dd>
						<ChannelName channel={channel} register="compact" />
					</dd>
				</div>
			)}
			{started && (
				<div>
					<dt>Started by</dt>
					<dd className={s.row}>
						<Face person={started.by} />
						<Timestamp time={started.at} now={now} />
					</dd>
				</div>
			)}
			{replies !== undefined && (
				<div>
					<dt>Replies</dt>
					<dd className={s.row}>
						{formatNumber(replies)}
						{lastReply && (
							<span className={s.meta}>
								Last reply <Timestamp time={lastReply} now={now} />
							</span>
						)}
					</dd>
				</div>
			)}
			{people !== undefined && people.length + unknownPeople > 0 && (
				<div>
					<dt>In this thread</dt>
					<dd>
						<ul className="grid gap-1.5">
							{people.map((person) => (
								<li key={person.name + (person.photo ?? "")}>
									<Face person={person} />
								</li>
							))}
							{unknownPeople > 0 && (
								<li>
									<Face
										person={{
											unknown: true,
											name:
												unknownPeople === 1
													? "Unknown account"
													: `${formatNumber(unknownPeople)} unknown accounts`,
										}}
									/>
								</li>
							)}
						</ul>
					</dd>
				</div>
			)}
		</dl>
	);
}
