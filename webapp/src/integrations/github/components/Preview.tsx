import { CommentIcon, FileCodeIcon, QuestionIcon, TagIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import type { NativeProps } from "@/domain/integrations/contract/native";
import type { CitationViews } from "@/domain/integrations/contract/views";
import type { ProviderReference, Visible } from "@/domain/items/item-reference";
import {
	isAvailableReference,
	isRemovedReference,
	isVisibleReference,
} from "@/domain/navigation/reference-visibility";
import { adapter } from "@/integrations/github/artwork";
import { metrics } from "@/integrations/github/foundations/metrics";
import { GitHubPreviewTitle } from "@/integrations/github/items/pull-request/Work";
import { formatDateTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { firstNonBlank, hasText } from "@/lib/text";
import { GitHubComment } from "./Comment";
import { GitHubDiff, GitHubLog } from "./Diff";
import { GitHubAvatar, type GitHubActor } from "./Identity";
import { Label as Badge } from "./Label";
import { State } from "./State";
import { signal, conversation } from "./states";
import s from "@/integrations/github/foundations/Primer.module.css";
import t from "@/integrations/github/items/pull-request/Conversation.module.css";
import w from "@/integrations/github/items/pull-request/Work.module.css";

type Props = NativeProps & { register?: Register };
function pathOf(record: NativeProps["to"]) {
	return record.place && !isAvailableReference(record.place) ? undefined : record.path;
}
function name(record: NativeProps["to"]) {
	return firstNonBlank(record.title, record.nativeLabel, pathOf(record)) ?? record.noun.one;
}
function status(record: Visible) {
	const { state, kind } = record;
	if (!state) {
		return;
	}
	const known =
		record.origin.provider === adapter.provider ? adapter.state(kind, state.code) : undefined;
	return known ?? signal(state.name, QuestionIcon, s.gray);
}

function Related({ item, check = false }: { item: ProviderReference; check?: boolean }) {
	if (!isVisibleReference(item)) {
		return <>Unavailable</>;
	}
	if (isRemovedReference(item)) {
		return <>Removed</>;
	}
	const value = status(item);
	const title = name(item);
	return (
		<>
			{check && value && <value.icon aria-hidden className={value.ink} size={metrics.icon} />}
			<bdi>{title}</bdi>
			{hasText(item.nativeLabel) && title !== item.nativeLabel && (
				<bdi dir="ltr" className={s.muted}>
					{item.nativeLabel}
				</bdi>
			)}
			{value &&
				(check ? (
					<small className={s.muted}>{value.label}</small>
				) : (
					<State state={value} register="compact" />
				))}
		</>
	);
}

function actorFor(person?: ProviderReference): GitHubActor | undefined {
	if (!isAvailableReference(person)) {
		return;
	}
	const { kind } = person;
	const login = firstNonBlank(person.nativeLabel, person.title);
	if (!hasText(login)) {
		return;
	}
	return {
		kind:
			kind === "app" || kind === "organization" || kind === "team" || kind === "bot"
				? kind
				: "person",
		login,
		name: person.title,
		avatar: address(person.avatarUrl)?.href,
	};
}
function Participants({ facts }: Pick<NativeProps, "facts">) {
	return facts?.people?.map(({ role, person }, i) => {
		const actor = actorFor(person);
		return (
			<span className={s.line} key={i}>
				{actor && <GitHubAvatar actor={actor} />}
				<span className={s.muted}>{role.name}</span> <Related item={person} />
			</span>
		);
	});
}
export function NativePreview({ to, facts, register = "native" }: Props) {
	if (isRemovedReference(to)) {
		return null;
	}
	const context = isAvailableReference(to.place) ? to.place : undefined;
	const place = context && firstNonBlank(context.path, context.nativeLabel, context.title);
	const repository = context?.kind === "github.repository" ? place : undefined;
	const path = pathOf(to);
	const title = name(to);
	const value = status(to);
	const Kind = adapter.kind(to.kind, to.state ? undefined : to.traits) ?? QuestionIcon;
	const labels = facts?.labels ?? [];
	const traits =
		to.traits?.filter((trait) => trait.name !== to.state?.name && trait.name !== value?.label) ??
		[];
	const isWork =
		to.kind === "github.pull_request" ||
		to.kind === "github.issue" ||
		to.kind === "scm.sub_issue" ||
		to.kind === "scm.discussion";
	return (
		<div className={cn(s.base, s.frame, s.stack, register === "compact" && s.compact)}>
			{context && context.kind !== "github.repository" && (
				<small className={cn(s.line, s.muted)}>
					<Related item={context} />
				</small>
			)}
			<GitHubPreviewTitle
				title={title}
				reference={to.nativeLabel === title ? undefined : to.nativeLabel}
				repository={repository === title ? undefined : repository}
			/>
			<div className={s.group}>
				{(!isWork || !value?.noun) && (
					<small className={cn(s.line, s.muted)}>
						<Kind aria-hidden />
						{to.noun.one}
					</small>
				)}
				{value && <State state={value} register={register} />}
				{traits.map((trait) => (
					<Badge key={trait.code} text={trait.name} tone="secondary" />
				))}
				{labels.map((label, i) => (
					<span className={s.pill} key={i}>
						<TagIcon aria-hidden size={metrics.small} />
						<Related item={label} />
					</span>
				))}
			</div>
			{hasText(path) && path !== title && path !== place && (
				<div className={s.line}>
					<FileCodeIcon aria-hidden />
					<code dir="ltr">{path}</code>
				</div>
			)}
			{(facts?.checks?.length ?? 0) > 0 && (
				<div className={s.box}>
					{facts?.checks?.map((check, i) => (
						<div key={i} className={cn(s.group, w.check)}>
							<Related item={check} check />
						</div>
					))}
				</div>
			)}
			{(facts?.people?.length ?? 0) > 0 && (
				<small className={cn(s.group, w.rule)}>
					<Participants facts={facts} />
				</small>
			)}
		</div>
	);
}

const comments = new Set([
	"comment",
	"scm.comment",
	"scm.issue_comment",
	"scm.pull_request_review_comment",
]);
function commentAuthor(people: NonNullable<NativeProps["facts"]>["people"], isComment: boolean) {
	// A pull request's author can differ from the author of its quoted comment.
	const credit =
		people?.find(({ role }) => role.code === "COMMENT_AUTHOR") ??
		(isComment ? people?.find(({ role }) => role.code === "AUTHOR") : undefined);
	return actorFor(credit?.person);
}
export function NativeEvidence({ to, facts, register = "native" }: Props) {
	const evidence = facts?.evidence;
	if (isRemovedReference(to) || !evidence || !hasText(evidence.text.trim())) {
		return null;
	}
	const isComment = comments.has(to.kind);
	if (isComment && to.state?.code === "DELETED") {
		return null;
	}
	if (evidence.kind === "diff") {
		const selection =
			evidence.diff?.text === evidence.text && evidence.diff.location === evidence.location
				? evidence.diff.selection
				: undefined;
		return <GitHubDiff diff={{ ...evidence, selection }} register={register} />;
	}
	if (evidence.kind === "log") {
		return <GitHubLog log={evidence} register={register} />;
	}
	const author = commentAuthor(facts.people, isComment);
	const review = author && {
		author,
		body: evidence.text,
		quote: evidence.quote,
		edited: isComment && to.state?.code === "EDITED",
	};
	const patch = evidence.diff;
	const location = evidence.location === patch?.location ? undefined : evidence.location;
	const changedPath = hasText(location) && hasText(patch?.location);
	const showByline = !author && (facts.people?.length ?? 0) > 0;
	return (
		<div className={cn(s.base, s.stack, register === "compact" && s.compact)}>
			{(hasText(location) || showByline) && (
				<div className={cn(s.line, s.muted)}>
					<CommentIcon aria-hidden />
					{showByline && <Participants facts={facts} />}{" "}
					{hasText(location) && <bdi>{location}</bdi>}
				</div>
			)}
			{patch && (
				<GitHubDiff diff={patch} review={changedPath ? undefined : review} register={register} />
			)}
			{changedPath && (
				<small className={s.muted}>The review and the excerpt have different locations.</small>
			)}
			{review && (!patch || changedPath) && <GitHubComment comment={review} register={register} />}
			{!review && (
				<div className={cn(s.box, s.stack, register === "compact" ? w.tight : s.pad)}>
					{hasText(evidence.quote) && (
						<blockquote className={t.quote} dir="auto">
							{evidence.quote}
						</blockquote>
					)}
					<div className={w.prose} dir="auto">
						{evidence.text}
					</div>
				</div>
			)}
			{evidence.replies && (
				<small className={cn(s.line, s.muted)}>
					<CommentIcon />
					{evidence.replies.count} {evidence.replies.count === 1 ? "reply" : "replies"}
				</small>
			)}
		</div>
	);
}

export const citations = {
	Comment: NativeEvidence,
	Resolution({ resolved }) {
		return <State state={resolved ? conversation.RESOLVED : conversation.UNRESOLVED} />;
	},
	Turn({ turn: { author, text, sent, message, edited }, byline }) {
		if (!hasText(author.nativeLabel)) {
			return (
				<div className="grid min-w-0 gap-1">
					{byline}
					<p dir="auto" className="whitespace-pre-wrap">
						{text}
					</p>
				</div>
			);
		}
		const photo = address(author.avatarUrl)?.href;
		const when = sent && formatDateTime(sent);
		return (
			<GitHubComment
				comment={{
					author: { kind: "person", login: author.nativeLabel, name: author.title, avatar: photo },
					when,
					whenUrl: message.url,
					edited,
					body: text,
				}}
			/>
		);
	},
	Diff({ diff, review, annotation }) {
		const turn = review?.turn;
		return (
			<GitHubDiff
				diff={diff}
				review={
					turn
						? {
								author: {
									kind: "person",
									login:
										firstNonBlank(turn.author.nativeLabel, turn.author.title) ??
										turn.author.noun.one,
									name: turn.author.title,
									avatar: address(turn.author.avatarUrl)?.href,
								},
								when: turn.sent && formatDateTime(turn.sent),
								whenUrl: turn.message.url,
								edited: turn.edited,
								body: turn.text,
								suggestion: review.suggestion,
							}
						: undefined
				}
			>
				{annotation}
			</GitHubDiff>
		);
	},
} satisfies CitationViews;
