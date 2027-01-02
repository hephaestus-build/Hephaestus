import { cn } from "cn";
import type { ReactNode } from "react";
import { Tooltip, TooltipTrigger, TooltipContent } from "@/components/ui/tooltip";
import type { Glyph, NativeState } from "@/domain/integrations/contract/define-integration";
import { GitLabStatusFailedIcon } from "@/integrations/gitlab/foundations/gitlab-icons";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const borderless = new Map<Glyph, Glyph>([
	[icon.StatusCanceledOutline, icon.StatusCanceledBorderless],
	[icon.StatusCreatedOutline, icon.StatusCreatedBorderless],
	[GitLabStatusFailedIcon, icon.StatusFailedBorderless],
	[icon.StatusManualOutline, icon.StatusManualBorderless],
	[icon.StatusPendingOutline, icon.StatusPendingBorderless],
	[icon.StatusPreparingOutline, icon.StatusPreparingBorderless],
	[icon.StatusRunningOutline, icon.StatusRunningBorderless],
	[icon.StatusScheduledOutline, icon.StatusScheduledBorderless],
	[icon.StatusSkippedOutline, icon.StatusSkippedBorderless],
	[icon.StatusSuccessOutline, icon.StatusSuccessBorderless],
	[icon.StatusWarningOutline, icon.StatusWarningBorderless],
]);

/** The graph exposes the job name and state together, even with text hidden. */
export function State({
	value,
	size = glSize.large,
	decorative = false,
}: {
	value: NativeState;
	size?: 16 | 24;
	decorative?: boolean;
}) {
	const Icon = borderless.get(value.icon) ?? value.icon;
	return (
		<span
			className={cn(css.dot, value.ink)}
			data-size={size}
			role={decorative ? undefined : "img"}
			aria-hidden={decorative}
			aria-label={decorative ? undefined : value.label}
			title={decorative ? undefined : value.label}
		>
			<Icon size={size === glSize.large ? glSize.icon : glSize.micro} aria-hidden />
		</span>
	);
}

export function StatusHint({ label, children }: { label: string; children: ReactNode }) {
	return (
		<Tooltip toggleable>
			<TooltipTrigger aria-label={label} className={css.hint}>
				{children}
			</TooltipTrigger>
			<TooltipContent>{label}</TooltipContent>
		</Tooltip>
	);
}
