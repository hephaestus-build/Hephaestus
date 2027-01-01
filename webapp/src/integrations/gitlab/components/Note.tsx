import { cn } from "cn";
import type { ReactNode } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { hasText } from "@/lib/text";
import { Badge } from "./Badge";
import { type Actor, GitLabAvatar } from "./Identity";
import { GitLabLineRange, type Selection } from "./LineRange";
import { GitLabReaction, type Reaction } from "./Reaction";
import { discussion } from "./states";
import { Timestamp } from "./Timestamp";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Note {
	text: string;
	/** The formatted text of a note from the tool. It replaces `text` on the screen. */
	body?: ReactNode;
	location?: string;
	author?: Actor;
	age?: string;
	timeUrl?: string;
	at?: Date;
	selection?: Selection;
	edited?: string;
	pending?: boolean;
	reactions?: readonly Reaction[];
}

export function GitLabNote({ note, register }: { note: Note; register: Register }) {
	const { author, age, at, selection, pending, edited, reactions, location } = note;
	return (
		<div
			className={cn(css.base, css.note, register === "compact" && css.dense)}
			data-pending={pending}
		>
			{(location !== undefined || selection !== undefined) && (
				<div className={css.bar}>
					<icon.CommentLines />
					<bdi>{location}</bdi>
					{selection && <GitLabLineRange selection={selection} />}
				</div>
			)}
			<div className={css.inset}>
				<div className={css.grow}>
					{(author !== undefined || age !== undefined || at !== undefined || pending === true) && (
						<div className={css.byline}>
							{author && (
								<GitLabAvatar
									actor={author}
									size={register === "compact" ? glSize.icon : glSize.large}
								/>
							)}
							<div className={css.row}>
								{author && (
									<>
										<bdi className={css.strong}>{author.name}</bdi>
										{hasText(author.handle) && (
											<bdi className={css.subtle} dir="ltr">
												@{author.handle}
											</bdi>
										)}
									</>
								)}
								{(at !== undefined || age !== undefined) && (
									<ProviderLink href={note.timeUrl}>
										<Timestamp at={at} age={age} />
									</ProviderLink>
								)}
								{pending === true && <Badge value={discussion.pending} register={register} />}
								{author?.type === "bot" && <span className={css.tag}>Bot</span>}
								{author?.role && <span className={css.tag}>{author.role}</span>}
							</div>
						</div>
					)}
					<div dir="auto" className={cn(css.prose, note.body !== undefined && css.rich)}>
						{note.body ?? note.text}
					</div>
					{edited !== undefined && <div className={css.subtle}>Edited {edited}</div>}
					{reactions && reactions.length > 0 && (
						<div className={css.reactions}>
							{reactions.map((reaction) => (
								<GitLabReaction key={reaction.name} reaction={reaction} />
							))}
						</div>
					)}
				</div>
			</div>
		</div>
	);
}
