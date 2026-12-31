import {
	LogoGithubIcon,
	LockupGithubIcon,
	GitPullRequestIcon,
	RepoIcon,
	GitBranchIcon,
	GitCommitIcon,
	CommentIcon,
	WorkflowIcon,
	ShieldCheckIcon,
	TagIcon,
	StarFillIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";
import { metrics } from "@/integrations/github/foundations/metrics";
import s from "@/integrations/github/foundations/Primer.module.css";

const markExample = (r: Register) => (
	<span className={cn(s.base, s.group)}>
		<Mark size={r === "native" ? metrics.portrait : metrics.avatar} aria-hidden />
		<span className="sr-only">GitHub</span>
	</span>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Identify the provider when the context is clear. */
export const Default = meta.story({ render: () => markExample("native") });
export const Wordmark = meta.story({
	render: () => (
		<div className="grid gap-6">
			<LogoGithubIcon className={s.mark} size={metrics.large} aria-label="GitHub" />
			<LockupGithubIcon className={s.mark} size={metrics.large} aria-label="GitHub" />
		</div>
	),
});
export const Icons = meta.story({
	render: () => (
		<div className="grid gap-6">
			<div className={cn(s.base, s.group)}>
				{[metrics.small, metrics.icon, metrics.avatar, metrics.inline, metrics.large].map(
					(size) => (
						<span key={size} className={s.line}>
							<GitPullRequestIcon size={size} />
							<small>{size} px</small>
						</span>
					),
				)}
			</div>
			<div className={cn(s.base, s.group)}>
				{[
					RepoIcon,
					GitBranchIcon,
					GitCommitIcon,
					CommentIcon,
					WorkflowIcon,
					ShieldCheckIcon,
					TagIcon,
					StarFillIcon,
				].map((Icon, index) => (
					<Icon key={index} size={metrics.avatar} />
				))}
			</div>
		</div>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => markExample("compact"),
});
