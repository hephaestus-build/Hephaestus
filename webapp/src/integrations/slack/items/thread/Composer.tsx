import { cn } from "cn";
import {
	AtSignIcon,
	CheckIcon,
	ChevronDownIcon,
	MicIcon,
	PlusIcon,
	SmileIcon,
	VideoIcon,
} from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { messageState } from "@/integrations/slack/components/states";
import { Up, Send } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { type Body, RichText } from "./Message";
import c from "./composer.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export type Draft =
	| { kind: "message"; channel: string; text?: Body }
	| { kind: "reply"; channel: string; text?: Body; broadcast: boolean }
	| { kind: "draft"; channel: string; text: Body }
	| { kind: "scheduled"; channel: string; text: Body; when: string };

export function SlackComposer({
	draft,
	focused = false,
	register = "native",
}: {
	draft: Draft;
	focused?: boolean;
	register?: Register;
}) {
	const compact = register === "compact";
	const { text, channel } = draft;
	const composing = draft.kind === "message" || draft.kind === "reply";
	const placeholder = draft.kind === "reply" ? "Reply to thread…" : `Message #${channel}`;
	const content =
		text !== undefined && text.length > 0 ? (
			<RichText text={text} />
		) : (
			<span className={c.placeholder}>{placeholder}</span>
		);
	return (
		<div data-register={register} className={cn(s.root, c.wrapper)} data-kind={draft.kind}>
			{composing ? (
				<div
					className={c.composer}
					data-focused={focused}
					data-has-text={text !== undefined && text.length > 0}
				>
					<div dir="auto" className={c.entry}>
						{content}
					</div>
					{!compact && (
						<div className={c.tools} aria-hidden>
							<span className={c.plus}>
								<PlusIcon size={icon.standard} />
							</span>
							{draft.kind === "reply" ? (
								<>
									<SmileIcon size={icon.standard} />
									<u>Aa</u>
								</>
							) : (
								<>
									<u>Aa</u>
									<SmileIcon size={icon.standard} />
									<AtSignIcon size={icon.standard} />
								</>
							)}
							<span className={c.media}>
								<VideoIcon size={icon.tool} />
								<MicIcon size={icon.standard} />
							</span>
							<span className={c.send}>
								{draft.kind === "reply" ? (
									<Up />
								) : (
									<>
										<Send size={icon.tool} />
										<ChevronDownIcon size={icon.standard} />
									</>
								)}
							</span>
						</div>
					)}
				</div>
			) : (
				<div className={cn(s.stack, !compact && [s.inset, s.paper])}>
					<div className={s.row}>
						<b>#{channel}</b>
						{draft.kind === "scheduled" ? (
							<span className={cn(s.meta, s.blue)}>
								<messageState.scheduled.icon />
								{messageState.scheduled.label} for {draft.when}
							</span>
						) : (
							<span className={s.meta}>
								<messageState.draft.icon />
								{messageState.draft.label}
							</span>
						)}
					</div>
					<div dir="auto">{content}</div>
				</div>
			)}
			{draft.kind === "reply" && (
				<div className={s.meta}>
					<span className={c.box} data-checked={draft.broadcast}>
						{draft.broadcast && <CheckIcon size={icon.small} aria-hidden />}
					</span>
					<span className="sr-only">{draft.broadcast ? "Checked" : "Unchecked"}</span>Also send to{" "}
					<b>#{channel}</b>
				</div>
			)}
		</div>
	);
}
