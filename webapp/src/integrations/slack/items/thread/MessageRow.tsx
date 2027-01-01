import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { SlackMessage, type PostedMessage } from "./Message";
import { MessageActions } from "./MessageActions";
import m from "./message.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function MessageRow({
	message,
	register = "native",
	hovered = false,
}: {
	message: PostedMessage;
	register?: Register;
	hovered?: boolean;
}) {
	return (
		<div className={cn(s.root, s.surface, m.row, m.actionExample)} data-hover={hovered}>
			<SlackMessage message={{ ...message, highlight: hovered }} register={register} />
			{hovered && (
				<div className={m.float}>
					<MessageActions />
				</div>
			)}
		</div>
	);
}
