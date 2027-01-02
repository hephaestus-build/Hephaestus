import { cn } from "cn";
import {
	GitLabCheckCircleIcon,
	GitLabErrorIcon,
} from "@/integrations/gitlab/foundations/gitlab-icons";
import { Warning, Information } from "@/integrations/gitlab/foundations/glyphs";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

const appearances = {
	success: GitLabCheckCircleIcon,
	warning: Warning,
	danger: GitLabErrorIcon,
	info: Information,
};
export function GitLabAlert({
	variant,
	title,
	text,
}: {
	variant: keyof typeof appearances;
	title?: string;
	text: string;
}) {
	const Icon = appearances[variant];
	return (
		<div className={cn(css.base, parts.alert)} data-variant={variant}>
			<Icon />
			<div className={css.stack}>
				{title !== undefined && <b>{title}</b>}
				<span>{text}</span>
			</div>
		</div>
	);
}
