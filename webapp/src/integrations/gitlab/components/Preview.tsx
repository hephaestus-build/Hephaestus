import { cn } from "cn";
import { GitLabUsersIcon } from "@/components/icons/gitlab-icons";
import type { CitationViews } from "@/integrations/citations/views";
import type { Register } from "@/integrations/define-integration";
import { adapter, suppliedState } from "@/integrations/gitlab/artwork";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import type { NativeProps } from "@/integrations/native";
import { formatDateTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import {
	isAvailableReference,
	isRemovedReference,
	isVisibleReference,
	type ProviderReference,
} from "@/lib/item-reference";
import { rendersContent } from "@/lib/react-node";
import { capitalise, firstNonBlank, hasText } from "@/lib/text";
import { Badge } from "./Badge";
import { GitLabDiff, GitLabLog } from "./Diff";
import { GitLabAvatar, type Actor } from "./Identity";
import { Label as IssueLabel } from "./Label";
import { GitLabNote } from "./Note";
import { State } from "./State";
import { mergeRequest, discussion as discussionState } from "./states";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

function Check({ item }: { item: ProviderReference }) {
	if (!isAvailableReference(item)) {
		return <Detail item={item} />;
	}
	const status = suppliedState(item);
	const Icon = adapter.kind(item.kind) ?? icon.Job;
	return (
		<div className={css.detail}>
			{status ? <State value={status} decorative /> : <Icon />}
			<span className={cn(css.row, css.grow)}>
				<bdi>{firstNonBlank(item.title, item.nativeLabel) ?? capitalise(item.noun.one)}</bdi>
				{hasText(item.title) && hasText(item.nativeLabel) && item.nativeLabel !== item.title && (
					<bdi dir="ltr" className={css.link}>
						{item.nativeLabel}
					</bdi>
				)}
			</span>
			{status && <span className={status.ink}>{status.label}</span>}
		</div>
	);
}

function Detail({ item }: { item: ProviderReference }) {
	if (!isVisibleReference(item)) {
		return (
			<span className={css.row}>
				<icon.Lock size={glSize.inline} />
				Unavailable
			</span>
		);
	}
	if (isRemovedReference(item)) {
		return <span>Removed</span>;
	}
	const status = suppliedState(item);
	const actor = actorFor(item);
	const path = item.place && !isAvailableReference(item.place) ? undefined : item.path;
	return (
		<span className={css.row}>
			<bdi>{firstNonBlank(item.title, item.nativeLabel, path) ?? item.noun.one}</bdi>
			{hasText(item.title) && hasText(item.nativeLabel) && item.nativeLabel !== item.title && (
				<bdi className={css.subtle}>
					{actor && ["person", "team", "account"].includes(item.kind)
						? `@${actor.handle}`
						: item.nativeLabel}
				</bdi>
			)}
			{status && <Badge value={status} register="compact" />}
		</span>
	);
}

function actorFor(person?: ProviderReference): Actor | undefined {
	if (!isAvailableReference(person) || !hasText(person.title) || !hasText(person.nativeLabel)) {
		return;
	}
	return {
		name: person.title,
		id: /^\d+$/u.test(person.id) ? Number(person.id) : undefined,
		handle: person.nativeLabel.replace(/^@/u, ""),
		type: person.kind === "team" ? "group" : undefined,
		avatarUrl: address(person.avatarUrl)?.href,
	};
}

function People({ facts, exclude }: { facts: NativeProps["facts"]; exclude?: ProviderReference }) {
	return facts?.people?.map(({ role, person }, i) => {
		if (person === exclude && role.code === "COMMENT_AUTHOR") {
			return null;
		}
		const name = isAvailableReference(person)
			? firstNonBlank(person.title, person.nativeLabel)
			: undefined;
		return (
			<div key={i} className={css.person}>
				{isAvailableReference(person) && hasText(name) ? (
					<GitLabAvatar
						actor={
							actorFor(person) ?? {
								name,
								handle: person.nativeLabel ?? name,
								type: person.kind === "team" ? "group" : undefined,
								avatarUrl: address(person.avatarUrl)?.href,
							}
						}
					/>
				) : (
					<GitLabUsersIcon />
				)}
				<div className={css.row}>
					<span className={css.strong}>{role.name}</span>
					<Detail item={person} />
				</div>
			</div>
		);
	});
}
function locationFor(to: NativeProps["to"]) {
	const { place } = to;
	const path = place && !isAvailableReference(place) ? undefined : to.path;
	const scope = isAvailableReference(place)
		? firstNonBlank(place.path, place.nativeLabel, place.title)
		: undefined;
	const numbered =
		to.kind !== "scm.pipeline" &&
		to.kind !== "pipeline" &&
		hasText(to.nativeLabel) &&
		/^[!&#]\d+$/u.test(to.nativeLabel);
	const fullPath = numbered ? (scope ?? path) : undefined;
	const reference =
		hasText(fullPath) && hasText(to.nativeLabel) && !fullPath.endsWith(to.nativeLabel)
			? `${fullPath}${to.nativeLabel}`
			: (fullPath ?? to.nativeLabel);
	const showPath =
		hasText(path) && ![scope, to.title, to.nativeLabel, reference, fullPath].includes(path);
	const showPlace = place !== undefined && !hasText(fullPath);

	return { numbered, reference, showPath, showPlace };
}

export function GitLabPreview({ to, facts, register }: NativeProps & { register: Register }) {
	if (isRemovedReference(to)) {
		return null;
	}
	const Icon = adapter.kind(to.kind, to.state ? undefined : to.traits) ?? icon.QuestionO;
	const status = suppliedState(to);
	const actor = ["person", "account", "team"].includes(to.kind) ? actorFor(to) : undefined;
	const { numbered, reference, showPath, showPlace } = locationFor(to);
	const traits =
		to.traits?.filter((trait) => trait.code !== to.state?.code && trait.name !== status?.label) ??
		[];
	const isCode = ["scm.commit", "scm.branch", "branch", "scm.tag", "scm.file"].includes(to.kind);
	return (
		<div className={cn(css.base, css.preview, register === "compact" && css.dense)}>
			{(status !== undefined || traits.length > 0) && (
				<div className={css.row}>
					{status && (
						<Badge
							value={status}
							register={register}
							textOnly={numbered && status.icon !== icon.QuestionO}
						/>
					)}
					{traits.map((trait) =>
						trait.code === "DRAFT" && to.kind === "scm.pull_request" ? (
							<Badge key={trait.code} value={mergeRequest.DRAFT} register={register} textOnly />
						) : (
							<span className={css.tag} key={trait.code}>
								{trait.code === "CONFIDENTIAL" && <icon.EyeSlash />}
								{trait.name}
							</span>
						),
					)}
				</div>
			)}
			{hasText(to.title) && to.title !== to.nativeLabel && (
				<bdi className={cn(css.strong, css.previewTitle)}>{to.title}</bdi>
			)}
			<div className={cn(css.row, css.referenceLine)}>
				{actor ? (
					<GitLabAvatar
						actor={actor}
						size={register === "compact" ? glSize.icon : glSize.profile}
					/>
				) : (
					<Icon />
				)}
				<span>{capitalise(to.noun.one)}</span>
				{hasText(reference) && (
					<bdi dir="ltr" className={isCode ? css.code : undefined}>
						{actor ? `@${actor.handle}` : reference}
					</bdi>
				)}
			</div>
			{(showPlace || showPath) && (
				<div className={cn(css.row, css.subtle)}>
					{showPlace && to.place && <Detail item={to.place} />}
					{showPath && <bdi className={css.code}>{to.path}</bdi>}
				</div>
			)}
			{facts?.labels && facts.labels.length > 0 && (
				<div className={css.row}>
					<icon.Label />
					{facts.labels.map((label, i) => {
						const title =
							isAvailableReference(label) && !label.state
								? firstNonBlank(label.title, label.nativeLabel)
								: undefined;
						return hasText(title) ? (
							<IssueLabel key={i} register={register} label={{ name: title }} />
						) : (
							<span className={css.tag} key={i}>
								<Detail item={label} />
							</span>
						);
					})}
				</div>
			)}
			<People facts={facts} />
			{facts?.checks && facts.checks.length > 0 && (
				<div className={css.checks}>
					{facts.checks.map((check, i) => (
						<Check key={i} item={check} />
					))}
				</div>
			)}
		</div>
	);
}

export function NativePreview({ to, facts }: NativeProps) {
	return <GitLabPreview to={to} facts={facts} register="native" />;
}

export function GitLabEvidence({ to, facts, register }: NativeProps & { register: Register }) {
	const evidence = facts?.evidence;
	if (!isAvailableReference(to) || !evidence || !hasText(evidence.text.trim())) {
		return null;
	}
	if (evidence.kind === "diff") {
		return <GitLabDiff diff={evidence} register={register} />;
	}
	if (evidence.kind === "log") {
		return <GitLabLog log={evidence} register={register} />;
	}
	const person = facts.people?.find(({ role }) => role.code === "COMMENT_AUTHOR")?.person;
	const author = actorFor(person);
	const diff = evidence.diff && hasText(evidence.diff.text.trim()) ? evidence.diff : undefined;
	const note = {
		text: evidence.text,
		at: facts.at,
		author,
		location: evidence.location === diff?.location ? undefined : evidence.location,
	};
	const discussion = (
		<>
			{facts.people?.some(
				(entry) => !author || entry.person !== person || entry.role.code !== "COMMENT_AUTHOR",
			) === true && (
				<div className={css.inset}>
					<People facts={facts} exclude={author ? person : undefined} />
				</div>
			)}
			<GitLabNote note={note} register={register} />
		</>
	);
	if (diff) {
		return (
			<GitLabDiff diff={diff} register={register}>
				{discussion}
			</GitLabDiff>
		);
	}
	return <div className={cn(css.base, css.panel, css.thread)}>{discussion}</div>;
}

export function NativeEvidence({ to, facts }: NativeProps) {
	return <GitLabEvidence to={to} facts={facts} register="native" />;
}

export const citations = {
	Comment: NativeEvidence,
	Resolution({ resolved }) {
		return (
			<Badge register="native" value={resolved ? discussionState.resolved : discussionState.open} />
		);
	},
	Turn({ turn: { author, text, sent, message }, byline }) {
		if (!hasText(author.title) || !hasText(author.nativeLabel)) {
			return (
				<div className="grid min-w-0 gap-1">
					{byline}
					<GitLabNote register="native" note={{ text }} />
				</div>
			);
		}
		const photo = address(author.avatarUrl)?.href;
		const when = sent && formatDateTime(sent);
		return (
			<GitLabNote
				register="native"
				note={{
					text,
					age: when,
					timeUrl: message.url,
					author: { name: author.title, handle: author.nativeLabel, avatarUrl: photo },
				}}
			/>
		);
	},
	Diff({ diff, path, children, annotation }) {
		return (
			<GitLabDiff
				diff={{ ...diff, location: diff.selection ? path : diff.location }}
				register="native"
			>
				{rendersContent(children) || rendersContent(annotation) ? (
					<>
						{children}
						{annotation}
					</>
				) : undefined}
			</GitLabDiff>
		);
	},
} satisfies CitationViews;
