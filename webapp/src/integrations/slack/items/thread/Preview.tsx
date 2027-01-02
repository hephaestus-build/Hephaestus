import { cn } from "cn";
import { isSameDay } from "date-fns";
import { CircleHelpIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import type { NativeProps } from "@/domain/integrations/contract/native";
import type { CitationViews } from "@/domain/integrations/contract/views";
import type { Visible } from "@/domain/items/item-reference";
import type { RefFacts } from "@/domain/items/ItemReference";
import { isAvailableReference, isRemovedReference } from "@/domain/navigation/reference-visibility";
import { adapter, channelTraits } from "@/integrations/slack/artwork";
import { icon, portrait } from "@/integrations/slack/foundations/metrics";
import { asDate, formatDate, formatTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { firstNonBlank, hasText } from "@/lib/text";

import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { SlackChannel } from "./Channel";
import { SlackMessage, type Replies } from "./Message";
import { SlackPerson } from "./Person";
import s from "@/integrations/slack/foundations/Colors.module.css";

export const slackSurface = cn(s.surface);

function photo(value?: string) {
	const supplied = address(value);
	if (supplied) {
		return supplied.href;
	}
	if (!hasText(value) || typeof location === "undefined") {
		return;
	}
	const local = URL.parse(value, location.href);
	return local &&
		local.origin === location.origin &&
		(local.protocol === "http:" || local.protocol === "https:") &&
		!local.username &&
		!local.password
		? local.href
		: undefined;
}

function identity(to: Visible) {
	const name = firstNonBlank(to.title, to.nativeLabel);
	return name === undefined ? undefined : { name, photo: photo(to.avatarUrl) };
}

type SlackReferenceProps = NativeProps & { register?: Register };

function referenceLabel(to: Visible) {
	return firstNonBlank(to.nativeLabel, to.title);
}

function Heading({ to, facts, register, message }: SlackReferenceProps & { message: boolean }) {
	const container = isAvailableReference(to.place) ? to.place : undefined;
	const place = container && referenceLabel(container);
	const parent =
		place !== undefined &&
		(container?.kind === "chat.channel" || container?.kind === "channel") &&
		((container.traits?.length ?? 0) > 0 || container.state?.code === "ARCHIVED") ? (
			<SlackChannel
				register={register}
				channel={{
					name: place,
					...channelTraits(container.traits),
					archived: container.state?.code === "ARCHIVED",
				}}
			/>
		) : (
			place !== undefined && <bdi className={message ? s.label : s.meta}>{place}</bdi>
		);
	if (message) {
		return parent;
	}
	const label = referenceLabel(to);
	const profile = to.kind === "person" || to.kind === "account" ? identity(to) : undefined;
	if (profile) {
		return <SlackPerson person={profile} register={register} />;
	}
	if ((to.kind === "chat.channel" || to.kind === "channel") && label !== undefined) {
		return (
			<SlackChannel
				register={register}
				channel={{
					name: label,
					...channelTraits(to.traits),
					archived: to.state?.code === "ARCHIVED",
				}}
			/>
		);
	}
	const Icon = adapter.kind(to.kind, to.traits);
	const text = facts?.evidence?.text;
	return (
		<div>
			<div className={s.row}>
				{Icon && <Icon size={icon.heading} />}
				<strong>{to.noun.one}</strong>
				{parent}
			</div>
			{label !== undefined && label !== to.noun.one && label !== text && <bdi>{label}</bdi>}
			{to.title !== undefined && to.title !== label && to.title !== text && (
				<div dir="auto">{to.title}</div>
			)}
		</div>
	);
}

function threadReplies(
	{ replies }: NonNullable<RefFacts["evidence"]>,
	time?: Date,
): Replies | undefined {
	if (!replies || !Number.isSafeInteger(replies.count) || replies.count <= 0) {
		return;
	}
	const latest = asDate(replies.at);
	if (!latest) {
		return { count: replies.count };
	}
	const day = time && isSameDay(latest, time) ? "" : `${formatDate(latest)} `;
	return { count: replies.count, last: `${day}at ${formatTime(latest).toUpperCase()}` };
}

function messageAuthor(kind: string, people: RefFacts["people"]) {
	// Only the explicit role can tie a particular reply to a person in a thread.
	const writer = people?.find(({ role }) => role.code === "MESSAGE_AUTHOR");
	const actor = (
		writer ??
		(kind === "chat.message" || kind === "message"
			? people?.find(({ role }) => role.code === "AUTHOR")
			: undefined)
	)?.person;
	return isAvailableReference(actor) ? identity(actor) : undefined;
}
export function NativePreview({ to, facts, register = "native" }: SlackReferenceProps) {
	if (isRemovedReference(to)) {
		return <span>Removed</span>;
	}
	if ((to.kind === "chat.message" || to.kind === "message") && to.state?.code === "DELETED") {
		return (
			<div className={cn(register === "native" && slackSurface)}>
				<SlackMessage register={register} message={{ state: "deleted" }} />
			</div>
		);
	}
	const excerpt = hasText(facts?.evidence?.text.trim()) ? facts.evidence : undefined;
	const time = to.kind === "chat.message" || to.kind === "message" ? asDate(facts?.at) : undefined;
	const author = messageAuthor(to.kind, facts?.people);
	const isMessage = excerpt?.kind === "message" || excerpt?.kind === "comment";
	const known = to.state && adapter.state(to.kind, to.state.code);
	const edited =
		(to.kind === "chat.message" || to.kind === "message") && to.state?.code === "EDITED";
	return (
		<div
			className={cn(s.root, s.stack, register === "native" && slackSurface)}
			data-register={register}
		>
			<Heading to={to} facts={facts} register={register} message={isMessage} />
			{to.state && !known && (
				<div className={s.meta}>
					<CircleHelpIcon size={icon.meta} aria-hidden />
					{to.state.name}
				</div>
			)}
			{edited && !isMessage && known && (
				<div className={s.meta}>
					<known.icon size={icon.meta} />
					{known.label}
				</div>
			)}
			{facts?.people?.map(({ person, role }) => {
				if (!isAvailableReference(person) || isMessage) {
					return null;
				}
				const entry = identity(person);
				return (
					entry && (
						<div key={person.id + role.code} className={s.row}>
							<Photo person={entry} size={portrait.inline} />
							<bdi>{entry.name}</bdi>
							<span className={s.meta}>{role.name}</span>
						</div>
					)
				);
			})}
			{(!isMessage || !to.place) && excerpt?.location !== undefined && (
				<div className={s.meta}>{excerpt.location}</div>
			)}
			{excerpt &&
				(isMessage ? (
					<SlackMessage
						register={register}
						message={{
							state: edited ? "edited" : "sent",
							author,
							time: time && formatTime(time).toUpperCase(),
							text: excerpt.text,
							replies: threadReplies(excerpt, time),
						}}
					/>
				) : (
					<blockquote className={s.quote} dir="auto">
						{excerpt.text}
					</blockquote>
				))}
		</div>
	);
}

export function NativeEvidence({ to, facts, register }: SlackReferenceProps) {
	if (!hasText(facts?.evidence?.text.trim()) || isRemovedReference(to)) {
		return <span>Excerpt unavailable</span>;
	}
	return <NativePreview to={to} facts={facts} register={register} />;
}

export const citations = {
	surface: slackSurface,
	groupByDay: true,
	Turn({ turn: { message, text, author, sent, edited } }) {
		const name = firstNonBlank(author.title, author.nativeLabel);
		const avatar = address(author.avatarUrl)?.href;
		return (
			<SlackMessage
				message={{
					state: edited === true || message.state?.code === "EDITED" ? "edited" : "sent",
					text,
					author: hasText(name) ? { name, photo: avatar } : undefined,
					time: sent && formatTime(sent).toUpperCase(),
					timeUrl: message.url,
				}}
			/>
		);
	},
} satisfies CitationViews;
