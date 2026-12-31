import type { ComponentType } from "react";
import s from "@/integrations/slack/foundations/Colors.module.css";

/** The font and colors that Slack's parts take from their page. */
export function slackSurface(Story: ComponentType) {
	return (
		<div className={s.root}>
			<Story />
		</div>
	);
}
