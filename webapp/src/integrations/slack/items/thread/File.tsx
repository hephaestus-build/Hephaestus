import { cn } from "cn";
import { BracesIcon, FileIcon, LinkIcon, VideoIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Code } from "@/integrations/slack/components/Code";
import { Canvas, Sound } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { type Body, RichText } from "./Message";
import f from "./file.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export type Attachment =
	| { kind: "file"; name: string; type: string; size: string }
	| { kind: "snippet"; name: string; language: string; text: string }
	| { kind: "canvas"; name: string; excerpt?: string }
	| { kind: "link"; site: string; title: string; description: Body }
	| { kind: "audio"; duration: string; wave: readonly number[]; transcript?: string }
	| { kind: "video"; duration: string; poster: string; description: string; transcript?: string };

export function SlackFile({
	item,
	register = "native",
}: {
	item: Attachment;
	register?: Register;
}) {
	const compact = register === "compact";
	if (item.kind === "link") {
		return (
			<div className={cn(s.root, s.quote)} data-register={register}>
				<div className={s.meta}>
					<LinkIcon size={icon.meta} aria-hidden />
					{item.site}
				</div>
				<b className={s.blue}>{item.title}</b>
				<div>
					<RichText text={item.description} />
				</div>
			</div>
		);
	}
	if (item.kind === "video" || item.kind === "audio") {
		const video = item.kind === "video";
		return (
			<div className={cn(s.root, s.stack, !compact && [s.paper, s.inset])} data-register={register}>
				{video && !compact && (
					<img
						className={f.poster}
						src={item.poster}
						alt={item.description}
						referrerPolicy="no-referrer"
					/>
				)}
				<div className={s.row}>
					{video ? <VideoIcon size={icon.heading} aria-hidden /> : <Sound size={icon.feature} />}
					{video ? "Video clip" : "Audio clip"}
					{!video && !compact && item.wave.length > 0 && (
						<svg
							viewBox={`0 0 ${item.wave.length * 5} 32`}
							preserveAspectRatio="none"
							className={f.wave}
							aria-hidden
						>
							<path
								d={item.wave
									.map((amplitude, i) => `M${i * 5 + 2} ${16 - amplitude / 2}v${amplitude}`)
									.join("")}
								fill="none"
								stroke="currentColor"
								strokeLinecap="round"
								strokeWidth="3"
							/>
						</svg>
					)}
					<small>{item.duration}</small>
				</div>
				{item.transcript !== undefined && (
					<div className={s.quote}>
						<small>Transcript</small>
						<div>{item.transcript}</div>
					</div>
				)}
			</div>
		);
	}
	const Icon = { file: FileIcon, canvas: Canvas, snippet: BracesIcon }[item.kind];
	return (
		<div data-register={register} className={cn(s.root, s.stack, !compact && [s.paper, s.inset])}>
			<div className={s.row}>
				<span className={f.icon} data-kind={item.kind}>
					<Icon size={compact ? icon.meta : icon.file} aria-hidden />
				</span>
				<div className={s.grow}>
					<bdi>
						<b>{item.name}</b>
					</bdi>
					<div className={s.meta}>
						{item.kind === "file" && `${item.size} · ${item.type}`}
						{item.kind === "canvas" && "Canvas"}
						{item.kind === "snippet" && `${item.language} snippet`}
					</div>
				</div>
			</div>
			{item.kind === "snippet" && <Code block text={item.text} />}
			{item.kind === "canvas" && item.excerpt !== undefined && <div>{item.excerpt}</div>}
		</div>
	);
}
